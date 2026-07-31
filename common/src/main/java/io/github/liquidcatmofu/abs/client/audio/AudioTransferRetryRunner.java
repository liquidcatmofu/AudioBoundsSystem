package io.github.liquidcatmofu.abs.client.audio;

import java.io.IOException;

final class AudioTransferRetryRunner {
    private AudioTransferRetryRunner() {}

    static <T> T execute(Attempt<T> attempt, Sleeper sleeper)
            throws IOException, InterruptedException {
        for (int attemptNumber = 1;
             attemptNumber <= AudioTransferRetryPolicy.MAX_ATTEMPTS;
             attemptNumber++) {
            try {
                return attempt.run();
            } catch (RetryableFailure e) {
                if (!AudioTransferRetryPolicy.shouldRetry(true, attemptNumber)) {
                    throw e;
                }
                sleeper.sleep(AudioTransferRetryPolicy.delayMillis(attemptNumber));
            }
        }
        throw new IOException("Audio transfer retry limit reached");
    }

    @FunctionalInterface
    interface Attempt<T> {
        T run() throws IOException, InterruptedException;
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    static final class RetryableFailure extends IOException {
        RetryableFailure(String message) {
            super(message);
        }
    }
}
