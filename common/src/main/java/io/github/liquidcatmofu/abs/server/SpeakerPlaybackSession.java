package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.audio.PlaybackTiming;
import io.github.liquidcatmofu.abs.network.PlayAudioPacket;
import net.minecraft.core.BlockPos;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/** Immutable metadata for the audio that actually started. Audio bytes stay in the server cache. */
public record SpeakerPlaybackSession(long id, String content, Path path, String hash, int durationTicks,
                                     long startedAtNanos, long endsAtTick, String title, String subtitle) {
    private static final AtomicLong IDS = new AtomicLong();

    public static long lastId() {
        return IDS.get();
    }

    public static SpeakerPlaybackSession start(String content, Path path, String hash, long durationTicks,
                                               long gameTick, long nowNanos, String title, String subtitle) {
        int duration = (int) Math.min(Integer.MAX_VALUE, durationTicks);
        return new SpeakerPlaybackSession(IDS.incrementAndGet(), content, path, hash, duration,
                nowNanos, gameTick + durationTicks, title, subtitle);
    }

    public long offsetMillis(long nowNanos) {
        return PlaybackTiming.offsetMillis(durationTicks, startedAtNanos, nowNanos);
    }

    public PlayAudioPacket packet(BlockPos pos, UUID token, long offsetMillis) {
        int elapsedTicks = (int) Math.min(durationTicks, (offsetMillis + 49L) / 50L);
        return new PlayAudioPacket(pos, token, hash, title, subtitle, durationTicks,
                offsetMillis, durationTicks - elapsedTicks);
    }
}
