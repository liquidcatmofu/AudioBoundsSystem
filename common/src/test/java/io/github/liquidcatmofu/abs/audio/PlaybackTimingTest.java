package io.github.liquidcatmofu.abs.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlaybackTimingTest {
    @Test
    void calculatesElapsedMillisecondsFromMonotonicTime() {
        assertEquals(2_345L, PlaybackTiming.offsetMillis(200L, 1_000_000_000L, 3_345_678_901L));
    }

    @Test
    void clampsOffsetAtPlaybackBounds() {
        assertEquals(0L, PlaybackTiming.offsetMillis(200L, 2_000L, 1_000L));
        assertEquals(10_000L, PlaybackTiming.offsetMillis(200L, 1_000L, 20_000_000_000L));
        assertEquals(0L, PlaybackTiming.offsetMillis(0L, 1_000L, 20_000_000_000L));
    }

    @Test
    void includesTransferDelayInClientOffset() {
        assertEquals(3.5F, PlaybackTiming.offsetSeconds(2_000L, 1_500_000_000L));
        assertEquals(0.0F, PlaybackTiming.offsetSeconds(-1, -1L));
    }

    @Test
    void detectsPlaybackThatEndedDuringTransfer() {
        org.junit.jupiter.api.Assertions.assertFalse(PlaybackTiming.hasEnded(200, 9.99F));
        org.junit.jupiter.api.Assertions.assertTrue(PlaybackTiming.hasEnded(200, 10.0F));
    }
}
