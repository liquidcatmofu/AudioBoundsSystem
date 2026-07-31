package io.github.liquidcatmofu.abs.mixin.client;

import com.mojang.blaze3d.audio.Channel;
import io.github.liquidcatmofu.abs.client.sound.ABSSpeakerSoundInstance;
import io.github.liquidcatmofu.abs.client.sound.PlaybackOffsetChannel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

@Mixin(SoundEngine.class)
public class SoundEngineMixin {
    @Unique private static final ThreadLocal<Float> abs$playbackOffset =
            ThreadLocal.withInitial(() -> 0.0F);

    @Inject(method = "play", at = @At("HEAD"))
    private void abs$capturePlaybackOffset(SoundInstance sound, CallbackInfo ci) {
        float offset = sound instanceof ABSSpeakerSoundInstance speaker
                ? speaker.getPlaybackOffsetSeconds() : 0.0F;
        abs$playbackOffset.set(offset);
    }

    @ModifyArg(
            method = "play",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/sounds/ChannelAccess$ChannelHandle;execute(Ljava/util/function/Consumer;)V"
            )
    )
    private Consumer<Channel> abs$preparePlaybackOffset(Consumer<Channel> original) {
        float offset = abs$playbackOffset.get();
        if (offset <= 0.0F) return original;
        return channel -> {
            original.accept(channel);
            ((PlaybackOffsetChannel) channel).abs$setPendingPlaybackOffset(offset);
        };
    }

    @Inject(method = "play", at = @At("RETURN"))
    private void abs$clearPlaybackOffset(SoundInstance sound, CallbackInfo ci) {
        abs$playbackOffset.remove();
    }
}
