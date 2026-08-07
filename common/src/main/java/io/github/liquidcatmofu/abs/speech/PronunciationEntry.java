package io.github.liquidcatmofu.abs.speech;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public record PronunciationEntry(
        String semanticId,
        Locale locale,
        String displayText,
        String reading,
        PronunciationStrategy strategy,
        String providerNotation,
        Map<String, Object> providerOverrides,
        int revision,
        ReviewStatus reviewStatus,
        java.util.Optional<SpeechReviewProvenance> reviewProvenance
) {
    public PronunciationEntry(
            String semanticId,
            Locale locale,
            String displayText,
            String reading,
            PronunciationStrategy strategy,
            String providerNotation,
            Map<String, Object> providerOverrides,
            int revision,
            ReviewStatus reviewStatus
    ) {
        this(semanticId, locale, displayText, reading, strategy, providerNotation,
                providerOverrides, revision, reviewStatus, java.util.Optional.empty());
    }

    public PronunciationEntry {
        if (semanticId == null || semanticId.isBlank() || locale == null
                || locale.toLanguageTag().equals("und") || displayText == null || displayText.isBlank()
                || reading == null || strategy == null || reviewStatus == null || revision < 0) {
            throw new IllegalArgumentException("invalid pronunciation entry");
        }
        reviewProvenance = reviewProvenance == null ? java.util.Optional.empty() : reviewProvenance;
        semanticId = nfc(semanticId.strip());
        displayText = nfc(displayText.strip());
        reading = nfc(reading.strip());
        providerNotation = providerNotation == null ? "" : nfc(providerNotation.strip());
        Map<String, Object> normalized = new LinkedHashMap<>();
        if (providerOverrides != null) {
            providerOverrides.entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> normalized.put(nfc(entry.getKey()), freezeJsonValue(entry.getValue())));
        }
        providerOverrides = Collections.unmodifiableMap(normalized);
    }

    private static Object freezeJsonValue(Object value) {
        if (value == null || value instanceof Boolean) return value;
        if (value instanceof String text) return nfc(text);
        if (value instanceof Number number) return new BigDecimal(number.toString()).stripTrailingZeros();
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.entrySet().stream().sorted((left, right) -> String.valueOf(left.getKey())
                            .compareTo(String.valueOf(right.getKey())))
                    .forEach(entry -> {
                        if (!(entry.getKey() instanceof String key)) {
                            throw new IllegalArgumentException("Provider override keys must be strings");
                        }
                        copy.put(nfc(key), freezeJsonValue(entry.getValue()));
                    });
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            list.forEach(item -> copy.add(freezeJsonValue(item)));
            return Collections.unmodifiableList(copy);
        }
        throw new IllegalArgumentException("Provider overrides must contain only JSON values");
    }

    private static String nfc(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC);
    }
}
