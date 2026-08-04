package io.github.liquidcatmofu.abs.speech;

import java.time.Instant;
import java.util.Map;

public record SpeechProvenance(
        SpeechResolutionMethod method,
        String providerId,
        boolean cacheHit,
        Instant preparedAt,
        Map<String, String> metadata
) {
    public SpeechProvenance {
        if (method == null) throw new IllegalArgumentException("method is required");
        providerId = providerId == null ? "" : providerId;
        if (preparedAt == null) throw new IllegalArgumentException("preparedAt is required");
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
