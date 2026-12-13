package io.github.liquidcatmofu.abs.server;

import dev.architectury.networking.NetworkManager;
import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.blockentity.SpeakerBlockEntity;
import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.github.liquidcatmofu.abs.network.AudioTransferChunkPacket;
import io.github.liquidcatmofu.abs.network.AudioTransferErrorPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Sends authorized audio files through bounded Minecraft custom-payload chunks. */
public final class AudioTransferService {
    public static final int MAX_AUDIO_BYTES = 64 * 1024 * 1024;
    public static final int MAX_CHUNK_BYTES = 30 * 1024;
    private static final int MAX_TRANSFERS_PER_PLAYER = 2;
    private static final int MAX_ACTIVE_TRANSFERS = 2;
    private static final int CHUNKS_PER_BATCH = 8;
    private static final long BATCH_DELAY_MILLIS = 50;

    private static final ActiveAudioTransfers activeTransfers =
            new ActiveAudioTransfers(MAX_ACTIVE_TRANSFERS, MAX_TRANSFERS_PER_PLAYER);
    private static volatile ScheduledExecutorService executor;

    private AudioTransferService() {}

    public static synchronized void start() {
        if (executor != null) return;
        executor = Executors.newScheduledThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "abs-audio-transfer");
            thread.setDaemon(true);
            return thread;
        });
    }

    public static synchronized void stop() {
        ScheduledExecutorService running = executor;
        executor = null;
        TokenStore.clear();
        activeTransfers.clear();
        if (running == null) return;
        running.shutdownNow();
        try {
            running.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static boolean isRunning() {
        return executor != null;
    }

    public static void discard(UUID token, UUID playerUuid) {
        TokenStore.discard(token, playerUuid);
        activeTransfers.finish(token, playerUuid);
    }

    public static void playerDisconnected(UUID playerUuid) {
        if (playerUuid == null) return;
        TokenStore.discardAll(playerUuid);
        activeTransfers.disconnect(playerUuid);
    }

    public static void request(ServerPlayer player, UUID token) {
        ScheduledExecutorService running = executor;
        if (running == null) {
            sendError(player, token, "Audio transfer service is stopped", true);
            return;
        }
        var requestedLevel = player.serverLevel();
        var connection = player.connection;
        var server = requestedLevel.getServer();
        UUID playerUuid = player.getUUID();
        ActiveAudioTransfers.StartResult startResult = activeTransfers.start(token, playerUuid);
        switch (startResult) {
            case BUSY -> {
                sendError(player, token, "Audio transfer service is busy", startResult.retryable());
                return;
            }
            case DUPLICATE -> {
                sendError(player, token, "Audio transfer is already in progress", startResult.retryable());
                return;
            }
            case STARTED -> {
            }
        }
        try {
            running.execute(() -> {
                if (!isActive(token, playerUuid)) return;
                var grant = TokenStore.claim(token, playerUuid, System.currentTimeMillis()).orElse(null);
                if (grant == null || grant.speaker() == null) {
                    sendError(player, token, "Audio request expired or was already used", false);
                    finishTransfer(token, playerUuid);
                    return;
                }
                try {
                    byte[] audio = readAudio(grant.file(), grant.hash());
                    server.execute(() -> {
                        if (!isActive(token, playerUuid)) return;
                        var level = player.serverLevel();
                        if (running == executor && level == requestedLevel && player.connection == connection
                                && connection.isAcceptingMessages() && server.getPlayerList().getPlayer(playerUuid) == player
                                && level.hasChunkAt(grant.speaker())
                                && level.getBlockEntity(grant.speaker()) instanceof SpeakerBlockEntity speaker
                                && speaker.beginTransfer(grant.sessionId(), grant.file(), grant.hash(),
                                        () -> sendBatch(running, player, playerUuid, token, audio, 0))) return;
                        finishTransfer(token, playerUuid);
                        sendError(player, token, "Playback unavailable", false);
                    });
                } catch (Exception e) {
                    AudioBoundsSystem.LOGGER.warn("ABS: failed to transfer audio for {}", player.getGameProfile().getName(), e);
                    sendError(player, token, "Audio transfer failed", false);
                    finishTransfer(token, playerUuid);
                }
            });
        } catch (RejectedExecutionException e) {
            finishTransfer(token, playerUuid);
            sendError(player, token, "Audio transfer service is stopping", true);
        }
    }

    private static void sendBatch(ScheduledExecutorService running, ServerPlayer player, UUID playerUuid,
                                  UUID token, byte[] audio, int startOffset) {
        if (!isActive(token, playerUuid)) return;
        int offset = startOffset;
        try {
            // First batch is split across the admission point and the transfer worker.
            int limit = startOffset == 0 ? 1 : CHUNKS_PER_BATCH - (startOffset == MAX_CHUNK_BYTES ? 1 : 0);
            for (int sent = 0; sent < limit && offset < audio.length; sent++) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                int end = Math.min(audio.length, offset + MAX_CHUNK_BYTES);
                FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                new AudioTransferChunkPacket(token, audio.length, offset,
                        Arrays.copyOfRange(audio, offset, end)).write(buf);
                NetworkManager.sendToPlayer(player, ABSNetwork.AUDIO_TRANSFER_CHUNK, buf);
                offset = end;
            }

            if (offset >= audio.length) {
                finishTransfer(token, playerUuid);
                return;
            }
            int nextOffset = offset;
            running.schedule(() -> sendBatch(running, player, playerUuid, token, audio, nextOffset),
                    startOffset == 0 ? 0 : BATCH_DELAY_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            sendError(player, token, "Audio transfer interrupted", false);
            finishTransfer(token, playerUuid);
        } catch (RejectedExecutionException e) {
            sendError(player, token, "Audio transfer service is stopping", true);
            finishTransfer(token, playerUuid);
        } catch (Exception e) {
            AudioBoundsSystem.LOGGER.warn("ABS: failed to send audio chunks to {}", player.getGameProfile().getName(), e);
            sendError(player, token, "Audio transfer failed", false);
            finishTransfer(token, playerUuid);
        }
    }

    private static boolean isActive(UUID token, UUID playerUuid) {
        return activeTransfers.isActive(token, playerUuid);
    }

    private static void finishTransfer(UUID token, UUID playerUuid) {
        activeTransfers.finish(token, playerUuid);
    }

    public static byte[] readAudio(Path path, String expectedHash) throws IOException {
        byte[] bytes = readAudio(path);
        if (!AudioContent.sha256(bytes).equals(expectedHash)) throw new IOException("Playback content changed");
        return bytes;
    }

    public static byte[] readAudio(Path path) throws IOException {
        if (!Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid media");
        long declaredSize = Files.size(path);
        if (declaredSize < 1 || declaredSize > MAX_AUDIO_BYTES) {
            throw new IOException("Audio file size is out of bounds: " + declaredSize);
        }
        byte[] bytes = new byte[(int) declaredSize];
        try (InputStream input = Files.newInputStream(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            if (input.readNBytes(bytes, 0, bytes.length) != bytes.length || input.read() != -1)
                throw new IOException("Audio file changed while being read");
        }
        AudioContent.requireOgg(bytes);
        return bytes;
    }

    private static void sendError(ServerPlayer player, UUID token, String message, boolean retryable) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        new AudioTransferErrorPacket(token, message, retryable).write(buf);
        NetworkManager.sendToPlayer(player, ABSNetwork.AUDIO_TRANSFER_ERROR, buf);
    }

}
