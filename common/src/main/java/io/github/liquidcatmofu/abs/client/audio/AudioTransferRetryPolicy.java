package io.github.liquidcatmofu.abs.client.audio;

public final class AudioTransferRetryPolicy {
    public static final int MAX_ATTEMPTS = 3;

    private AudioTransferRetryPolicy() {}

    public static boolean shouldRetry(boolean retryable, int attempt) {
        return retryable && attempt >= 1 && attempt < MAX_ATTEMPTS;
    }

    public static long delayMillis(int attempt) {
        return 200L * Math.max(1, attempt);
    }
}
