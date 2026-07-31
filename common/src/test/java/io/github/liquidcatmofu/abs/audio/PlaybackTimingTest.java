package io.github.liquidcatmofu.abs.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlaybackTimingTest {
    @Test
    void calculatesElapsedTicksFromServerEndTime() {
        assertEquals(40L, PlaybackTiming.offsetTicks(200L, 1_160L, 1_000L));
    }

    @Test
    void clampsOffsetAtPlaybackBounds() {
        assertEquals(0L, PlaybackTiming.offsetTicks(200L, 1_250L, 1_000L));
        assertEquals(200L, PlaybackTiming.offsetTicks(200L, 1_000L, 1_001L));
        assertEquals(0L, PlaybackTiming.offsetTicks(0L, 1_000L, 1_001L));
    }

    @Test
    void includesTransferDelayInClientOffset() {
        assertEquals(3.5F, PlaybackTiming.offsetSeconds(40, 1_500_000_000L));
        assertEquals(0.0F, PlaybackTiming.offsetSeconds(-1, -1L));
    }

    @Test
    void detectsPlaybackThatEndedDuringTransfer() {
        org.junit.jupiter.api.Assertions.assertFalse(PlaybackTiming.hasEnded(200, 9.99F));
        org.junit.jupiter.api.Assertions.assertTrue(PlaybackTiming.hasEnded(200, 10.0F));
    }
}
