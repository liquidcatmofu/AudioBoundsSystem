package io.github.liquidcatmofu.abs.client.sound;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.resources.ResourceLocation;

import java.util.concurrent.ConcurrentHashMap;

@Environment(EnvType.CLIENT)
public final class ABSDynamicSoundStore {
    private static final ConcurrentHashMap<ResourceLocation, byte[]> STORE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<ResourceLocation, Float> PLAYBACK_OFFSETS = new ConcurrentHashMap<>();

    private ABSDynamicSoundStore() {}

    public static void put(ResourceLocation loc, byte[] bytes, float playbackOffsetSeconds) {
        STORE.put(loc, bytes);
        PLAYBACK_OFFSETS.put(loc, Math.max(0.0F, playbackOffsetSeconds));
    }

    public static byte[] get(ResourceLocation loc) {
        return STORE.get(loc);
    }

    public static float getPlaybackOffset(ResourceLocation loc) {
        return PLAYBACK_OFFSETS.getOrDefault(loc, 0.0F);
    }

    public static void remove(ResourceLocation loc) {
        STORE.remove(loc);
        PLAYBACK_OFFSETS.remove(loc);
    }
}
