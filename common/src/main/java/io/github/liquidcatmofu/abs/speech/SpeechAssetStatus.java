package io.github.liquidcatmofu.abs.speech;

public enum SpeechAssetStatus {
    AVAILABLE,
    NEEDS_REVIEW,
    APPROVED,
    STALE,
    INVALID,
    REJECTED;

    /** True for statuses that are already usable without a pending review decision. */
    public boolean isUsable() {
        return this == AVAILABLE || this == APPROVED;
    }
}
