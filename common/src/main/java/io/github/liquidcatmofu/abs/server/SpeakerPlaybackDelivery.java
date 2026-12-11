package io.github.liquidcatmofu.abs.server;

import dev.architectury.networking.NetworkManager;
import dev.architectury.platform.Platform;
import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.github.liquidcatmofu.abs.network.PlaybackScope;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.Map;

/** Server-thread-only, connection-scoped negotiation and delivery. */
public final class SpeakerPlaybackDelivery {
    private static final int READY_TIMEOUT_TICKS = 200;
    private static final Map<ServerGamePacketListenerImpl, State> connections = new HashMap<>();
    private static long generation;

    private SpeakerPlaybackDelivery() {}

    public static void hello(ServerPlayer player) {
        if (!current(player) || connections.containsKey(player.connection)) return;
        // Architectury Forge 9.2 advertises the client's C2S IDs as its receive list.
        // The v2-only HELLO explicitly declares support for all three S2C messages.
        if (Platform.isFabric() && (!NetworkManager.canPlayerReceive(player, ABSNetwork.PLAYBACK_SCOPE)
                || !NetworkManager.canPlayerReceive(player, ABSNetwork.PLAY_AUDIO_V2)
                || !NetworkManager.canPlayerReceive(player, ABSNetwork.STOP_AUDIO_V2))) return;
        openScope(player, player.serverLevel().dimension(), false);
    }

    public static void transition(ServerPlayer player, ResourceKey<Level> destination) {
        AudioTransferService.playerDisconnected(player.getUUID());
        if (connections.containsKey(player.connection)) openScope(player, destination, true);
    }

    private static void openScope(ServerPlayer player, ResourceKey<Level> destination, boolean transition) {
        PlaybackScope scope = new PlaybackScope(++generation, destination.location());
        connections.put(player.connection, new State(scope, transition,
                player.serverLevel().getServer().getTickCount() + READY_TIMEOUT_TICKS));
        FriendlyByteBuf buf = buffer();
        scope.write(buf);
        buf.writeBoolean(transition);
        NetworkManager.sendToPlayer(player, ABSNetwork.PLAYBACK_SCOPE, buf);
    }

    public static void ready(ServerPlayer player, PlaybackScope received) {
        State state = connections.get(player.connection);
        if (!current(player) || state == null || !state.accept(received, player.serverLevel().dimension().location(),
                player.serverLevel().getServer().getTickCount())) return;
        // Before initial negotiation completes, legacy playback is already allowed.
        state.lastLegacyId = state.transition ? 0 : SpeakerPlaybackSession.lastId();
        if (state.transition) SpeakerPlaybackTracker.syncPlayer(player);
    }

    public static void start(ServerPlayer player, BlockPos pos, SpeakerPlaybackSession session, long offsetMillis) {
        State state = connections.get(player.connection);
        if (state != null) {
            var level = player.serverLevel();
            StartRoute route = state.routeStart(level.dimension().location(), level.getServer().getTickCount());
            if (route == StartRoute.RENEW && current(player)) {
                // A live, eligible start can replace an expired challenge. The accepted
                // READY catches up from the active sessions, including this start.
                openScope(player, level.dimension(), true);
            }
            if (route != StartRoute.SEND) return;
        }
        FriendlyByteBuf buf = buffer();
        boolean scoped = scoped(state, session);
        if (scoped) {
            state.scope.write(buf);
            buf.writeVarLong(session.id());
        }
        session.packet(pos, AudioTransferService.generateToken(session.path(), player.getUUID()), offsetMillis).write(buf);
        NetworkManager.sendToPlayer(player, scoped ? ABSNetwork.PLAY_AUDIO_V2 : ABSNetwork.PLAY_AUDIO, buf);
    }

    public static void stop(ServerPlayer player, BlockPos pos, SpeakerPlaybackSession session) {
        State state = connections.get(player.connection);
        if (state != null && state.waitingForDestination()) return;
        FriendlyByteBuf buf = buffer();
        boolean scoped = scoped(state, session);
        if (scoped) {
            state.scope.write(buf);
            buf.writeVarLong(session.id());
        }
        buf.writeBlockPos(pos);
        NetworkManager.sendToPlayer(player, scoped ? ABSNetwork.STOP_AUDIO_V2 : ABSNetwork.STOP_AUDIO, buf);
    }

    public static void disconnected(ServerPlayer player) {
        connections.remove(player.connection);
    }

    public static void clear() {
        connections.clear();
    }

    private static boolean scoped(State state, SpeakerPlaybackSession session) {
        return state != null && state.ready && session.id() > state.lastLegacyId;
    }

    private static boolean current(ServerPlayer player) {
        return player.serverLevel().getServer().getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private static FriendlyByteBuf buffer() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    enum StartRoute { SEND, WAIT, RENEW }

    static final class State {
        private final PlaybackScope scope;
        private final boolean transition;
        private final int deadline;
        private boolean ready;
        private long lastLegacyId;

        State(PlaybackScope scope, boolean transition, int deadline) {
            this.scope = scope;
            this.transition = transition;
            this.deadline = deadline;
        }

        boolean accept(PlaybackScope received, ResourceLocation dimension, int tick) {
            if (ready || !scope.equals(received) || !scope.dimension().equals(dimension) || expired(tick)) return false;
            ready = true;
            return true;
        }

        StartRoute routeStart(ResourceLocation dimension, int tick) {
            if (!waitingForDestination()) return StartRoute.SEND;
            return expired(tick) && scope.dimension().equals(dimension) ? StartRoute.RENEW : StartRoute.WAIT;
        }

        private boolean waitingForDestination() {
            return transition && !ready;
        }

        private boolean expired(int tick) {
            return deadline - tick < 0;
        }
    }
}
