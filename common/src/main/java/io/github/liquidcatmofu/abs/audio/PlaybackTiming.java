package io.github.liquidcatmofu.abs.audio;

public final class PlaybackTiming {
    private static final double TICKS_PER_SECOND = 20.0D;
    private static final double NANOS_PER_SECOND = 1_000_000_000.0D;

    private PlaybackTiming() {}

    public static long offsetMillis(long durationTicks, long playbackStartedAtNanos, long currentNanos) {
        if (durationTicks <= 0L) {
            return 0L;
        }
        long durationMillis = durationTicks > Long.MAX_VALUE / 50L
                ? Long.MAX_VALUE : durationTicks * 50L;
        long elapsedNanos = Math.max(0L, currentNanos - playbackStartedAtNanos);
        return Math.min(durationMillis, elapsedNanos / 1_000_000L);
    }

    public static float offsetSeconds(long initialOffsetMillis, long transferElapsedNanos) {
        double initialSeconds = Math.max(0L, initialOffsetMillis) / 1_000.0D;
        double transferSeconds = Math.max(0L, transferElapsedNanos) / NANOS_PER_SECOND;
        return (float) (initialSeconds + transferSeconds);
    }

    public static boolean hasEnded(int durationTicks, float offsetSeconds) {
        return durationTicks <= 0 || offsetSeconds >= durationTicks / TICKS_PER_SECOND;
    }
}
