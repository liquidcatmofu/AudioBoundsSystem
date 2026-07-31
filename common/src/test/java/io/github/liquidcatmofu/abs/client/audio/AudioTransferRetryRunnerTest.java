package io.github.liquidcatmofu.abs.client.audio;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AudioTransferRetryRunnerTest {
    @Test
    void retriesBusyFailureAndReturnsSuccessfulTransfer() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        List<Long> delays = new ArrayList<>();

        byte[] result = AudioTransferRetryRunner.execute(() -> {
            if (attempts.incrementAndGet() == 1) {
                throw new AudioTransferRetryRunner.RetryableFailure("busy");
            }
            return new byte[] {1, 2, 3};
        }, delays::add);

        assertEquals(2, attempts.get());
        assertEquals(List.of(200L), delays);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new byte[] {1, 2, 3}, result);
    }

    @Test
    void persistentBusyStopsAtThreeAttempts() {
        AtomicInteger attempts = new AtomicInteger();
        List<Long> delays = new ArrayList<>();

        assertThrows(AudioTransferRetryRunner.RetryableFailure.class,
                () -> AudioTransferRetryRunner.execute(() -> {
                    attempts.incrementAndGet();
                    throw new AudioTransferRetryRunner.RetryableFailure("busy");
                }, delays::add));

        assertEquals(3, attempts.get());
        assertEquals(List.of(200L, 400L), delays);
    }

    @Test
    void nonRetryableFailureStopsImmediately() {
        AtomicInteger attempts = new AtomicInteger();

        assertThrows(IOException.class, () -> AudioTransferRetryRunner.execute(() -> {
            attempts.incrementAndGet();
            throw new IOException("rejected");
        }, ignored -> {}));

        assertEquals(1, attempts.get());
    }

    @Test
    void cancellationDuringBackoffPreventsAnotherAttempt() {
        AtomicInteger attempts = new AtomicInteger();

        assertThrows(InterruptedException.class, () -> AudioTransferRetryRunner.execute(() -> {
            attempts.incrementAndGet();
            throw new AudioTransferRetryRunner.RetryableFailure("busy");
        }, ignored -> {
            throw new InterruptedException("cancelled");
        }));

        assertEquals(1, attempts.get());
    }
}
