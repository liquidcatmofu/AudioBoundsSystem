package io.github.liquidcatmofu.abs.speech;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public record SpeechCatalogSnapshot(
        int schemaVersion,
        int keyFormatVersion,
        long revision,
        Instant updatedAt,
        List<SpeechCatalogEntry> entries
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    public SpeechCatalogSnapshot {
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported catalog schema version: " + schemaVersion);
        }
        if (keyFormatVersion != SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION) {
            throw new IllegalArgumentException("unsupported speech key format version: " + keyFormatVersion);
        }
        if (revision < 0 || updatedAt == null || entries == null) {
            throw new IllegalArgumentException("invalid catalog snapshot");
        }
        Map<String, SpeechCatalogEntry> unique = new LinkedHashMap<>();
        for (SpeechCatalogEntry entry : entries) {
            if (entry == null || unique.putIfAbsent(entry.persistenceId(), entry) != null) {
                throw new IllegalArgumentException("catalog contains a null or duplicate key");
            }
        }
        entries = List.copyOf(unique.values());
    }

    public static SpeechCatalogSnapshot empty() {
        return new SpeechCatalogSnapshot(CURRENT_SCHEMA_VERSION,
                SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION, 0, Instant.EPOCH, List.of());
    }

    public Optional<SpeechCatalogEntry> find(SpeechAssetKey key) {
        String id = SpeechAssetKeyCanonicalizer.persistenceId(key);
        return entries.stream().filter(entry -> entry.persistenceId().equals(id)).findFirst();
    }

    public Optional<SpeechCatalogEntry> findByPersistenceId(String persistenceId) {
        if (persistenceId == null || !persistenceId.matches("[0-9a-f]{64}")) return Optional.empty();
        return entries.stream().filter(entry -> entry.persistenceId().equals(persistenceId)).findFirst();
    }
}
