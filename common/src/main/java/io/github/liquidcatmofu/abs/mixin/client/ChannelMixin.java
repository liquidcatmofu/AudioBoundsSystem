package io.github.liquidcatmofu.abs.mixin.client;

import com.mojang.blaze3d.audio.Channel;
import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.client.sound.SkippingAudioStream;
import net.minecraft.client.sounds.AudioStream;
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
public class ChannelMixin {
    @Unique private static final float MAX_STREAM_OFFSET_SECONDS = 0.95F;

    @Shadow @Final private int source;
    @Shadow private AudioStream stream;

    @Inject(method = "play", at = @At("HEAD"))
    private void abs$compensateStartupDelay(CallbackInfo ci) {
        if (!(stream instanceof SkippingAudioStream skippingStream)) return;
        float delaySeconds = Math.min(
                skippingStream.getStartupDelaySeconds(), MAX_STREAM_OFFSET_SECONDS);
        if (delaySeconds <= 0.0F) return;

        AL10.alSourcef(source, AL11.AL_SEC_OFFSET, delaySeconds);
        AudioBoundsSystem.LOGGER.debug(
                "ABS: compensated streamed audio startup by {}s", delaySeconds);
    }
}
