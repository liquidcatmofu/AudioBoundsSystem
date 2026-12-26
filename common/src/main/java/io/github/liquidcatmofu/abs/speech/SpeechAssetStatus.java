package io.github.liquidcatmofu.abs.speech;

public enum SpeechAssetStatus {
    AVAILABLE,
    NEEDS_REVIEW,
    APPROVED,
    STALE,
    INVALID,
    REJECTED;

    /** True for statuses usable for reads/preview under the active authorization mode. */
    public boolean isUsable(boolean detailedAuthorization) {
        // New standard-mode registrations become AVAILABLE without a review workflow.
        // Detailed mode keeps its existing approved-only visibility contract.
        return this == APPROVED || (!detailedAuthorization && this == AVAILABLE);
    }
}
