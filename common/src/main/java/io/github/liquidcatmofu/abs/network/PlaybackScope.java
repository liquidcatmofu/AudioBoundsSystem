package io.github.liquidcatmofu.abs.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** A server-issued generation. Only the current player connection may acknowledge it. */
public record PlaybackScope(long generation, ResourceLocation dimension) {
    public void write(FriendlyByteBuf buf) {
        buf.writeVarLong(generation);
        buf.writeResourceLocation(dimension);
    }

    public static PlaybackScope read(FriendlyByteBuf buf) {
        return new PlaybackScope(buf.readVarLong(), buf.readResourceLocation());
    }
}
