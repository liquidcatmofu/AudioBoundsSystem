package io.github.liquidcatmofu.abs.mixin.client;

import com.mojang.blaze3d.audio.Channel;
import io.github.liquidcatmofu.abs.client.sound.PlaybackOffsetChannel;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Channel.class)
public class ChannelMixin implements PlaybackOffsetChannel {
    @Shadow @Final private int source;
    @Unique private float abs$pendingPlaybackOffset;

    @Override
    public void abs$setPendingPlaybackOffset(float offsetSeconds) {
        abs$pendingPlaybackOffset = Math.max(0.0F, offsetSeconds);
    }

    @Inject(method = "play", at = @At("HEAD"))
    private void abs$applyPlaybackOffset(CallbackInfo ci) {
        if (abs$pendingPlaybackOffset <= 0.0F) return;
        AL10.alSourcef(source, AL11.AL_SEC_OFFSET, abs$pendingPlaybackOffset);
        abs$pendingPlaybackOffset = 0.0F;
    }
}
