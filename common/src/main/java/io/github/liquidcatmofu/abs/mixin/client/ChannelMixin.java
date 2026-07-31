package io.github.liquidcatmofu.abs.mixin.client;

import com.mojang.blaze3d.audio.Channel;
import io.github.liquidcatmofu.abs.client.sound.SkippingAudioStream;
import net.minecraft.client.sounds.AudioStream;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Channel.class)
public class ChannelMixin {
    @Unique private boolean abs$seekingStream;

    @Inject(method = "attachBufferStream", at = @At("HEAD"))
    private void abs$identifySeekingStream(AudioStream stream, CallbackInfo ci) {
        abs$seekingStream = stream instanceof SkippingAudioStream;
    }

    @ModifyConstant(method = "attachBufferStream", constant = @Constant(intValue = 4))
    private int abs$reduceInitialBuffering(int original) {
        return abs$seekingStream ? 1 : original;
    }

    @Inject(method = "attachBufferStream", at = @At("RETURN"))
    private void abs$clearSeekingStream(AudioStream stream, CallbackInfo ci) {
        abs$seekingStream = false;
    }
}
