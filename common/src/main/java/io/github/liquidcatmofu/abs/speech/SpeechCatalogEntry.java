package io.github.liquidcatmofu.abs.speech;

import java.text.Normalizer;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public record SpeechCatalogEntry(
        SpeechAssetKey key,
        String absAudioAssetId,
        String contentHash,
        SpeechGranularity granularity,
        SpeechAssetStatus status,
        SpeechAssetOrigin origin,
        Optional<ManualProductionStatus> manualProductionStatus,
        Instant createdAt,
        Map<String, String> metadata,
        Optional<SpeechReviewProvenance> reviewProvenance
) {
    public SpeechCatalogEntry(
            SpeechAssetKey key,
            String absAudioAssetId,
            String contentHash,
            SpeechGranularity granularity,
            SpeechAssetStatus status,
            SpeechAssetOrigin origin,
            Optional<ManualProductionStatus> manualProductionStatus,
            Instant createdAt,
            Map<String, String> metadata
    ) {
        this(key, absAudioAssetId, contentHash, granularity, status, origin,
                manualProductionStatus, createdAt, metadata, Optional.empty());
    }

    public SpeechCatalogEntry {
        if (key == null || granularity == null || status == null || origin == null || createdAt == null) {
            throw new IllegalArgumentException("catalog entry fields are required");
        }
        if (absAudioAssetId == null || absAudioAssetId.isBlank()) {
            throw new IllegalArgumentException("ABS audio asset id is required");
        }
        if (contentHash == null || !contentHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("content hash must be a lowercase SHA-256");
        }
        if (!absAudioAssetId.equals("abs-speech:sha256:" + contentHash)) {
            throw new IllegalArgumentException("ABS speech asset id must match its content hash");
        }
        manualProductionStatus = manualProductionStatus == null ? Optional.empty() : manualProductionStatus;
        reviewProvenance = reviewProvenance == null ? Optional.empty() : reviewProvenance;
        if ((origin == SpeechAssetOrigin.LIVE_SYNTHESIS || origin == SpeechAssetOrigin.BATCH_SYNTHESIS)
                && manualProductionStatus.isPresent()) {
            throw new IllegalArgumentException("synthesized assets cannot have manual production status");
        }
        Map<String, String> normalized = new LinkedHashMap<>();
        if (metadata != null) {
            metadata.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
                if (entry.getKey() == null || entry.getValue() == null) {
                    throw new IllegalArgumentException("metadata must not contain nulls");
                }
                normalized.put(nfc(entry.getKey()), nfc(entry.getValue()));
            });
        }
        metadata = Map.copyOf(normalized);
    }

    public String persistenceId() {
        return SpeechAssetKeyCanonicalizer.persistenceId(key);
    }

    private static String nfc(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC);
    }
}
