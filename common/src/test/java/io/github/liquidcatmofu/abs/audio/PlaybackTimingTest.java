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
}
