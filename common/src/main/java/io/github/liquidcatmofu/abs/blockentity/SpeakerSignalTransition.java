package io.github.liquidcatmofu.abs.blockentity;

import io.github.liquidcatmofu.abs.data.RedstoneMode;

/** Pure transition rules for speaker redstone input. */
final class SpeakerSignalTransition {
    enum Action {
        NONE,
        START,
        STOP
    }

    private SpeakerSignalTransition() {}

    static Action onSignalChange(RedstoneMode mode, boolean wasPowered,
                                 boolean powered, boolean playing) {
        if (wasPowered == powered) return Action.NONE;
        if (mode == RedstoneMode.LEVEL) {
            return powered ? Action.START : Action.STOP;
        }
        if (!powered) return Action.NONE;
        return playing ? Action.STOP : Action.START;
    }
}
