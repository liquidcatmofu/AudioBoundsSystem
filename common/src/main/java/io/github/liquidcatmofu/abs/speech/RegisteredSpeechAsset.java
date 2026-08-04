package io.github.liquidcatmofu.abs.speech;

import java.time.Duration;

public record RegisteredSpeechAsset(String audioAssetId, String contentHash, Duration duration) {
    public RegisteredSpeechAsset {
        if (audioAssetId == null || audioAssetId.isBlank()) throw new IllegalArgumentException("asset id is required");
        if (contentHash == null || !contentHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("content hash must be a lowercase SHA-256");
        }
        if (duration == null || duration.isNegative()) throw new IllegalArgumentException("duration is invalid");
    }
}
