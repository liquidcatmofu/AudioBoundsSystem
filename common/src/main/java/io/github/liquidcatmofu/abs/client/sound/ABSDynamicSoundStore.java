package io.github.liquidcatmofu.abs.client.sound;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.resources.ResourceLocation;

import java.util.concurrent.ConcurrentHashMap;

@Environment(EnvType.CLIENT)
public final class ABSDynamicSoundStore {
    private static final ConcurrentHashMap<ResourceLocation, byte[]> STORE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<ResourceLocation, PlaybackStart> PLAYBACK_STARTS = new ConcurrentHashMap<>();

    private ABSDynamicSoundStore() {}

    public static void put(ResourceLocation loc, byte[] bytes, float playbackOffsetSeconds) {
        STORE.put(loc, bytes);
        PLAYBACK_STARTS.put(loc, new PlaybackStart(
                Math.max(0.0F, playbackOffsetSeconds), System.nanoTime()));
    }

    public static byte[] get(ResourceLocation loc) {
        return STORE.get(loc);
    }

    public static PlaybackStart getPlaybackStart(ResourceLocation loc) {
        return PLAYBACK_STARTS.get(loc);
    }

    public static void remove(ResourceLocation loc) {
        STORE.remove(loc);
        PLAYBACK_STARTS.remove(loc);
    }

    public record PlaybackStart(float offsetSeconds, long referenceNanos) {}
}
