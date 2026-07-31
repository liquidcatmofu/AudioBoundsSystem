package io.github.liquidcatmofu.abs.audio;

public final class PlaybackTiming {
    private PlaybackTiming() {}

    public static long offsetTicks(long durationTicks, long playbackEndsAtTick, long currentTick) {
        if (durationTicks <= 0L) {
            return 0L;
        }
        long remainingTicks = Math.max(0L, playbackEndsAtTick - currentTick);
        return Math.min(durationTicks, Math.max(0L, durationTicks - remainingTicks));
    }
}
