package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.blockentity.SpeakerBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/** Tracks active speakers so players joining mid-playback can be synchronized immediately. */
public final class SpeakerPlaybackTracker {
    private static final SpeakerPlaybackRegistry<ResourceKey<Level>> activeSpeakers =
            new SpeakerPlaybackRegistry<>();

    private SpeakerPlaybackTracker() {}

    public static void track(ServerLevel level, BlockPos pos) {
        activeSpeakers.track(level.dimension(), pos);
    }

    public static void untrack(ServerLevel level, BlockPos pos) {
        activeSpeakers.untrack(level.dimension(), pos);
    }

    public static void syncPlayer(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        ResourceKey<Level> dimension = level.dimension();
        for (BlockPos pos : activeSpeakers.snapshot(dimension)) {
            if (level.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker && speaker.isPlaying()) {
                speaker.syncPlaybackTo(player);
            } else {
                activeSpeakers.untrack(dimension, pos);
            }
        }
    }

    public static void clear() {
        activeSpeakers.clear();
    }
}
