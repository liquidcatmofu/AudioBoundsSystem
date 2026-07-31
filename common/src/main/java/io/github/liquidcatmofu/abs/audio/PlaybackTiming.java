package io.github.liquidcatmofu.abs.audio;

public final class PlaybackTiming {
    private static final double TICKS_PER_SECOND = 20.0D;
    private static final double NANOS_PER_SECOND = 1_000_000_000.0D;

    private PlaybackTiming() {}

    public static long offsetTicks(long durationTicks, long playbackEndsAtTick, long currentTick) {
        if (durationTicks <= 0L) {
            return 0L;
        }
        long remainingTicks = Math.max(0L, playbackEndsAtTick - currentTick);
        return Math.min(durationTicks, Math.max(0L, durationTicks - remainingTicks));
    }

    public static float offsetSeconds(int initialOffsetTicks, long transferElapsedNanos) {
        double initialSeconds = Math.max(0, initialOffsetTicks) / TICKS_PER_SECOND;
        double transferSeconds = Math.max(0L, transferElapsedNanos) / NANOS_PER_SECOND;
        return (float) (initialSeconds + transferSeconds);
    }

    public static boolean hasEnded(int durationTicks, float offsetSeconds) {
        return durationTicks <= 0 || offsetSeconds >= durationTicks / TICKS_PER_SECOND;
    }
}
