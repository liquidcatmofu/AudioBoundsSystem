package io.github.liquidcatmofu.abs.client;

import dev.architectury.networking.NetworkManager;
import io.github.liquidcatmofu.abs.client.audio.SpeakerAudioManager;
import io.github.liquidcatmofu.abs.client.gui.LibraryBrowserScreen;
import io.github.liquidcatmofu.abs.client.gui.WorldObjectOperationScreen;
import io.github.liquidcatmofu.abs.client.subtitle.SubtitleOverlayManager;
import io.github.liquidcatmofu.abs.network.PlayAudioPacket;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.UUID;

@Environment(EnvType.CLIENT)
public final class ClientPacketHandler {
    private ClientPacketHandler() {}

    public static void queuePlayback(NetworkManager.PacketContext context, Runnable action) {
        Minecraft client = Minecraft.getInstance();
        var connection = client.getConnection();
        context.queue(() -> {
            if (connection != null && connection == client.getConnection()) action.run();
        });
    }

    public static void onLegacyPlay(PlayAudioPacket packet, long receivedAtNanos) {
        if (!ClientPlaybackScopes.INSTANCE.acceptsLegacy(Minecraft.getInstance())) return;
        onPlayAudio(packet.pos(), packet.token(), packet.contentHash(), packet.trackTitle(), packet.subtitle(),
                packet.audioDurationTicks(), packet.playbackOffsetMillis(), packet.subtitleDurationTicks(), receivedAtNanos);
    }

    public static void onLegacyStop(BlockPos pos) {
        if (ClientPlaybackScopes.INSTANCE.acceptsLegacy(Minecraft.getInstance())) onStopAudio(pos);
    }

    public static void onPlayAudio(BlockPos pos, UUID token, String contentHash,
                                   String trackTitle, String subtitle, int audioDurationTicks,
                                   long playbackOffsetMillis, int subtitleDurationTicks,
                                   long receivedAtNanos) {
        ClientPlaybackScopes.INSTANCE.refresh(Minecraft.getInstance());
        SpeakerAudioManager.INSTANCE.play(
                pos, token, contentHash, audioDurationTicks, playbackOffsetMillis, receivedAtNanos);
        long queuedNanos = Math.max(0L, System.nanoTime() - receivedAtNanos);
        int queuedTicks = (int) Math.min(Integer.MAX_VALUE, queuedNanos / 50_000_000L);
        SubtitleOverlayManager.INSTANCE.show(
                pos, trackTitle, subtitle, Math.max(0, subtitleDurationTicks - queuedTicks));
    }

    public static void onStopAudio(BlockPos pos) {
        SpeakerAudioManager.INSTANCE.stop(pos);
        SubtitleOverlayManager.INSTANCE.clear(pos);
    }

    public static void onLibraryFoldersResponse(List<LibraryFolderInfo> folders) {
        if (Minecraft.getInstance().screen instanceof LibraryBrowserScreen browser) {
            browser.onFoldersReceived(folders);
        }
    }

    public static void onFolderContentsResponse(String folderId, List<LibraryEntryInfo> audio,
                                                List<LibraryEntryInfo> tts, List<LibraryEntryInfo> seqs) {
        if (Minecraft.getInstance().screen instanceof LibraryBrowserScreen browser) {
            browser.onContentsReceived(folderId, audio, tts, seqs);
        }
    }

    public static void onWorldObjectAccess(WorldObjectAccessInfo access) {
        if (Minecraft.getInstance().screen instanceof WorldObjectOperationScreen screen
                && screen.worldObjectPos().equals(access.pos())) {
            screen.onWorldObjectAccess(access);
        }
    }

    public static void onWorldObjectOperationResult(
            BlockPos pos, String operation, boolean success,
            String message, String copyValue) {
        if (Minecraft.getInstance().screen instanceof WorldObjectOperationScreen screen
                && screen.worldObjectPos().equals(pos)) {
            screen.onWorldObjectOperationResult(operation, success, message, copyValue);
        }
    }
}
