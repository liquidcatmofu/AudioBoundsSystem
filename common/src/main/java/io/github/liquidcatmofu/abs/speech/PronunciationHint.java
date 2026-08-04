package io.github.liquidcatmofu.abs.speech;

import java.text.Normalizer;
import java.util.Map;

/** Provider-neutral pronunciation hint attached to spoken content. */
public record PronunciationHint(String surface, String reading, Map<String, String> metadata) {
    public PronunciationHint {
        if (surface == null || surface.isBlank()) {
            throw new IllegalArgumentException("pronunciation surface must not be blank");
        }
        if (reading == null || reading.isBlank()) {
            throw new IllegalArgumentException("pronunciation reading must not be blank");
        }
        surface = Normalizer.normalize(surface, Normalizer.Form.NFC);
        reading = Normalizer.normalize(reading, Normalizer.Form.NFC);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
