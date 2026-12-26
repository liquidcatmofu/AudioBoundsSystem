package io.github.liquidcatmofu.abs.speech;

import java.time.Instant;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public record PronunciationDictionarySnapshot(
        int schemaVersion,
        long revision,
        Instant updatedAt,
        List<PronunciationEntry> entries
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    public PronunciationDictionarySnapshot {
        if (schemaVersion != CURRENT_SCHEMA_VERSION || revision < 0 || updatedAt == null || entries == null) {
            throw new IllegalArgumentException("invalid pronunciation dictionary snapshot");
        }
        Map<String, PronunciationEntry> unique = new LinkedHashMap<>();
        for (PronunciationEntry entry : entries) {
            if (entry == null || unique.putIfAbsent(identity(entry.semanticId(), entry.locale()), entry) != null) {
                throw new IllegalArgumentException("duplicate pronunciation identity");
            }
        }
        entries = List.copyOf(unique.values());
    }

    public static PronunciationDictionarySnapshot empty() {
        return new PronunciationDictionarySnapshot(CURRENT_SCHEMA_VERSION, 0, Instant.EPOCH, List.of());
    }

    public Optional<PronunciationEntry> find(String semanticId, Locale locale) {
        String id = identity(semanticId, locale);
        return entries.stream().filter(entry -> identity(entry.semanticId(), entry.locale()).equals(id)).findFirst();
    }

    public static String identity(String semanticId, Locale locale) {
        if (semanticId == null || locale == null) throw new IllegalArgumentException("identity fields are required");
        return locale.toLanguageTag() + "\u0000"
                + Normalizer.normalize(semanticId.strip(), Normalizer.Form.NFC);
    }
}
