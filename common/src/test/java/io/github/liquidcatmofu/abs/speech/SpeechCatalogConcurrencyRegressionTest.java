package io.github.liquidcatmofu.abs.speech;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.AbstractCollection;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Deterministic regression for a stale Catalog snapshot overwriting a dictionary STALE transition. */
class SpeechCatalogConcurrencyRegressionTest {
    private static final Instant NOW = Instant.parse("2026-08-04T12:00:00Z");

    @TempDir
    Path worldRoot;

    @Test
    void catalogCommitPreservesConcurrentDictionaryStaleInvalidation() throws Exception {
        SpeechCatalog.resetForTests(Clock.fixed(NOW, ZoneOffset.UTC));
        SpeechCatalog.init(worldRoot);
        SpeechCatalogEntry approved = entry("public:station:1", 1, SpeechAssetStatus.APPROVED);
        SpeechCatalog.commit(List.of(approved));

        SpeechCatalogEntry added = entry("public:station:2", 1, SpeechAssetStatus.NEEDS_REVIEW);
        AtomicBoolean triggered = new AtomicBoolean();
        AbstractCollection<SpeechCatalogEntry> triggeringEntries = new AbstractCollection<>() {
            @Override
            public Iterator<SpeechCatalogEntry> iterator() {
                if (triggered.compareAndSet(false, true)) {
                    try {
                        PronunciationDictionary.upsert(new PronunciationEntry(
                                "public:station:1", Locale.JAPAN, "日本橋", "にっぽんばし",
                                PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of("accent", 1),
                                2, ReviewStatus.APPROVED));
                    } catch (IOException failure) {
                        throw new RuntimeException(failure);
                    }
                }
                return List.of(approved, added).iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };

        SpeechCatalog.commit(triggeringEntries);

        assertEquals(SpeechAssetStatus.STALE,
                SpeechCatalog.snapshot().find(approved.key()).orElseThrow().status(),
                "dictionary STALE invalidation must not be clobbered by a stale Catalog snapshot");
        assertEquals(SpeechAssetStatus.NEEDS_REVIEW,
                SpeechCatalog.snapshot().find(added.key()).orElseThrow().status());
    }

    private static SpeechCatalogEntry entry(String semanticId, int pronunciationRevision,
                                            SpeechAssetStatus status) {
        String hash = (status == SpeechAssetStatus.APPROVED ? "a" : "b").repeat(64);
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                semanticId, pronunciationRevision, 1);
        return new SpeechCatalogEntry(key, "abs-speech:sha256:" + hash, hash,
                SpeechGranularity.PHRASE, status, SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.of(ManualProductionStatus.IMPORTED), NOW.minusSeconds(60), Map.of());
    }
}
