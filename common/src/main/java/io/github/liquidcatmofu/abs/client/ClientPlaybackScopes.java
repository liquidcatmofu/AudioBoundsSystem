package io.github.liquidcatmofu.abs.client;

import dev.architectury.networking.NetworkManager;
import io.github.liquidcatmofu.abs.blockentity.SpeakerBlockEntity;
import io.github.liquidcatmofu.abs.client.audio.SpeakerAudioManager;
import io.github.liquidcatmofu.abs.client.audio.PlaybackSequence;
import io.github.liquidcatmofu.abs.client.subtitle.SubtitleOverlayManager;
import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.github.liquidcatmofu.abs.network.PlayAudioPacket;
import io.github.liquidcatmofu.abs.network.PlaybackScope;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;

import java.util.HashMap;
import java.util.Map;

/** All methods run on the client game thread. */
public final class ClientPlaybackScopes {
    public static final ClientPlaybackScopes INSTANCE = new ClientPlaybackScopes();
    private static final long CHUNK_WAIT_NANOS = 5_000_000_000L;
    private static final long SCOPE_WAIT_NANOS = 10_000_000_000L;
    private final Map<BlockPos, Pending> pending = new HashMap<>();
    private final PlaybackSequence<BlockPos> sessions = new PlaybackSequence<>();
    private ClientPacketListener connection;
    private ClientLevel level;
    private PlaybackScope requested;
    private long requestedAtNanos;
    private PlaybackScope ready;
    private long lastGeneration;
    private boolean helloSent;
    private boolean scopedOnly;
    private int negotiationTicks;

    private ClientPlaybackScopes() {}

    public void tick(Minecraft client) {
        refresh(client);
        if (requested != null && System.nanoTime() - requestedAtNanos >= SCOPE_WAIT_NANOS) requested = null;
        if (level == null || connection == null || client.player == null) return;
        if (!helloSent && negotiationTicks < 200) {
            negotiationTicks++;
        }
        if (!helloSent && negotiationTicks < 200 && NetworkManager.canServerReceive(ABSNetwork.PLAYBACK_HELLO)
                && NetworkManager.canServerReceive(ABSNetwork.PLAYBACK_READY)) {
            helloSent = true;
            NetworkManager.sendToServer(ABSNetwork.PLAYBACK_HELLO, buffer());
        }
        if (requested != null && requested.dimension().equals(level.dimension().location())
                && level.hasChunkAt(client.player.blockPosition())) {
            ready = requested;
            requested = null;
            sessions.begin(ready.generation());
            FriendlyByteBuf buf = buffer();
            ready.write(buf);
            NetworkManager.sendToServer(ABSNetwork.PLAYBACK_READY, buf);
        }
        var waiting = pending.entrySet().iterator();
        while (waiting.hasNext()) {
            var entry = waiting.next();
            Pending play = entry.getValue();
            long elapsed = System.nanoTime() - play.receivedAtNanos;
            if (elapsed >= CHUNK_WAIT_NANOS || play.packet.playbackOffsetMillis()
                    + elapsed / 1_000_000L >= play.packet.audioDurationTicks() * 50L) {
                waiting.remove();
                sessions.forget(entry.getKey());
                SpeakerAudioManager.INSTANCE.discardToken(play.packet.token());
            } else if (speakerLoaded(entry.getKey())) {
                waiting.remove();
                deliver(play.packet, play.receivedAtNanos);
            }
        }
        sessions.prune(pos -> {
            if (pending.containsKey(pos) || SpeakerAudioManager.INSTANCE.hasPlayback(pos)) return false;
            SubtitleOverlayManager.INSTANCE.clear(pos);
            return true;
        });
    }

    public void challenge(PlaybackScope scope, boolean transition) {
        refresh(Minecraft.getInstance());
        if (connection == null || !helloSent || scope.generation() <= lastGeneration) return;
        lastGeneration = scope.generation();
        requested = scope;
        requestedAtNanos = System.nanoTime();
        ready = null;
        if (transition) {
            scopedOnly = true;
            resetPlayback();
        }
    }

    public void start(PlaybackScope scope, long id, PlayAudioPacket packet, long receivedAtNanos) {
        refresh(Minecraft.getInstance());
        BlockPos pos = packet.pos();
        if (!current(scope) || !sessions.start(scope.generation(), pos, id)) return;
        cancelPending(pos);
        if (speakerLoaded(pos)) {
            deliver(packet, receivedAtNanos);
        } else {
            ClientPacketHandler.onStopAudio(pos);
            pending.put(pos, new Pending(packet, receivedAtNanos));
        }
    }

    public void stop(PlaybackScope scope, long id, BlockPos pos) {
        refresh(Minecraft.getInstance());
        if (!current(scope) || !sessions.stop(scope.generation(), pos, id)) return;
        cancelPending(pos);
        ClientPacketHandler.onStopAudio(pos);
    }

    public void disconnected() {
        connection = null;
        level = null;
        resetNegotiation();
        resetPlayback();
    }

    void refresh(Minecraft client) {
        if (connection != client.getConnection()) {
            connection = client.getConnection();
            resetNegotiation();
            resetPlayback();
        }
        if (level != client.level) {
            if (level != null && ready != null) scopedOnly = true;
            level = client.level;
            ready = null;
            resetPlayback();
        }
    }

    private void resetNegotiation() {
        helloSent = false;
        scopedOnly = false;
        negotiationTicks = 0;
        lastGeneration = 0;
        ready = null;
        requested = null;
    }

    private void resetPlayback() {
        pending.clear();
        sessions.clear();
        SpeakerAudioManager.INSTANCE.stopAll();
        SubtitleOverlayManager.INSTANCE.clear();
    }

    public boolean acceptsLegacy(Minecraft client) {
        refresh(client);
        return !scopedOnly;
    }

    private void cancelPending(BlockPos pos) {
        Pending previous = pending.remove(pos);
        if (previous != null) SpeakerAudioManager.INSTANCE.discardToken(previous.packet.token());
    }

    private boolean current(PlaybackScope scope) {
        return scope.equals(ready) && level != null && scope.dimension().equals(level.dimension().location());
    }

    private boolean speakerLoaded(BlockPos pos) {
        return level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof SpeakerBlockEntity;
    }

    private static void deliver(PlayAudioPacket packet, long receivedAtNanos) {
        ClientPacketHandler.onPlayAudio(packet.pos(), packet.token(), packet.contentHash(), packet.trackTitle(),
                packet.subtitle(), packet.audioDurationTicks(), packet.playbackOffsetMillis(),
                packet.subtitleDurationTicks(), receivedAtNanos);
    }

    private static FriendlyByteBuf buffer() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    private record Pending(PlayAudioPacket packet, long receivedAtNanos) {}
}
