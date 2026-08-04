package io.github.liquidcatmofu.abs.speech;

import java.time.Duration;

/** Lightweight reference to audio already registered with ABS. */
public record PreparedSpeechSegment(
        String audioAssetId,
        String contentHash,
        Duration estimatedDuration
) {
    public PreparedSpeechSegment {
        if (audioAssetId == null || audioAssetId.isBlank()) {
            throw new IllegalArgumentException("audioAssetId must not be blank");
        }
        if (contentHash == null || !contentHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("contentHash must be a lowercase SHA-256");
        }
        if (estimatedDuration == null || estimatedDuration.isNegative()) {
            throw new IllegalArgumentException("estimatedDuration must not be negative");
        }
    }
}
