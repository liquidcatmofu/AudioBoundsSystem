package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.blockentity.SpeakerBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.Comparator;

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
        var active = new ArrayList<SpeakerBlockEntity>();
        for (BlockPos pos : activeSpeakers.snapshot(dimension)) {
            if (!level.hasChunkAt(pos)) continue;
            if (level.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker && speaker.isPlaying()) {
                active.add(speaker);
            } else {
                activeSpeakers.untrack(dimension, pos);
            }
        }
        // Starts are ordered by ID both in live delivery and in a scope's catch-up batch.
        active.sort(Comparator.comparingLong(SpeakerBlockEntity::playbackId));
        active.forEach(speaker -> speaker.syncPlaybackTo(player));
    }

    public static void stopAll(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            for (BlockPos pos : activeSpeakers.snapshot(level.dimension())) {
                if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker) {
                    speaker.clearPlayback();
                }
            }
        }
        clear();
    }

    public static void clear() {
        activeSpeakers.clear();
    }
}
