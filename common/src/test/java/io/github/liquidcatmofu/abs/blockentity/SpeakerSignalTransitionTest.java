package io.github.liquidcatmofu.abs.blockentity;

import io.github.liquidcatmofu.abs.data.RedstoneMode;
import org.junit.jupiter.api.Test;

import static io.github.liquidcatmofu.abs.blockentity.SpeakerSignalTransition.Action.NONE;
import static io.github.liquidcatmofu.abs.blockentity.SpeakerSignalTransition.Action.START;
import static io.github.liquidcatmofu.abs.blockentity.SpeakerSignalTransition.Action.STOP;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SpeakerSignalTransitionTest {
    @Test
    void levelStartsOnPowerAndStopsWhenPowerIsRemoved() {
        assertEquals(START, SpeakerSignalTransition.onSignalChange(
                RedstoneMode.LEVEL, false, true, false));
        assertEquals(STOP, SpeakerSignalTransition.onSignalChange(
                RedstoneMode.LEVEL, true, false, true));
        assertEquals(NONE, SpeakerSignalTransition.onSignalChange(
                RedstoneMode.LEVEL, true, true, true));
        assertEquals(NONE, SpeakerSignalTransition.onSignalChange(
                RedstoneMode.LEVEL, false, false, false));
    }

    @Test
    void pulseTogglesOnlyOnRisingEdges() {
        assertEquals(START, SpeakerSignalTransition.onSignalChange(
                RedstoneMode.PULSE, false, true, false));
        assertEquals(NONE, SpeakerSignalTransition.onSignalChange(
                RedstoneMode.PULSE, true, false, true));
        assertEquals(STOP, SpeakerSignalTransition.onSignalChange(
                RedstoneMode.PULSE, false, true, true));
        assertEquals(NONE, SpeakerSignalTransition.onSignalChange(
                RedstoneMode.PULSE, true, true, true));
    }
}
