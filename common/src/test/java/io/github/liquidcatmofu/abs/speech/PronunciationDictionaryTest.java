package io.github.liquidcatmofu.abs.speech;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PronunciationDictionaryTest {
    private static final Instant NOW = Instant.parse("2026-08-04T12:00:00Z");

    @TempDir
    Path worldRoot;

    @Test
    void revisionChangeAtomicallyPersistsAndMarksOlderCatalogAssetStale() throws Exception {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        SpeechCatalog.resetForTests(clock);
        PronunciationDictionary.resetForTests(clock);
        SpeechCatalog.init(worldRoot);
        PronunciationDictionary.init(worldRoot);
        SpeechCatalogEntry asset = assetAtRevision(1);
        SpeechCatalog.commit(List.of(asset));
        PronunciationDictionary.upsert(entry(1, "にほんばし"));

        PronunciationDictionarySnapshot changed = PronunciationDictionary.upsert(entry(2, "にっぽんばし"));

        assertEquals(2, changed.revision());
        assertEquals(SpeechAssetStatus.STALE,
                SpeechCatalog.snapshot().find(asset.key()).orElseThrow().status());
        PronunciationDictionary.resetForTests(clock);
        PronunciationDictionary.init(worldRoot);
        assertEquals("にっぽんばし", PronunciationDictionary.snapshot()
                .find("public:station.mtr:12345", Locale.JAPAN).orElseThrow().reading());
        assertEquals(SpeechAssetStatus.STALE,
                SpeechCatalog.snapshot().find(asset.key()).orElseThrow().status());
    }

    @Test
    void contentChangeAtSameRevisionIsRejected() throws Exception {
        PronunciationDictionary.resetForTests(Clock.fixed(NOW, ZoneOffset.UTC));
        PronunciationDictionary.init(worldRoot);
        PronunciationDictionary.upsert(entry(1, "にほんばし"));

        assertThrows(IllegalArgumentException.class,
                () -> PronunciationDictionary.upsert(entry(1, "にっぽんばし")));
    }

    @Test
    void reviewStatusCanChangeWithoutInvalidatingAudioRevision() throws Exception {
        PronunciationDictionary.resetForTests(Clock.fixed(NOW, ZoneOffset.UTC));
        PronunciationDictionary.init(worldRoot);
        PronunciationDictionary.upsert(entry(1, "にほんばし"));
        PronunciationEntry approved = new PronunciationEntry("public:station.mtr:12345", Locale.JAPAN,
                "日本橋", "にほんばし", PronunciationStrategy.PHRASE_DICTIONARY, "",
                Map.of("accent", 1), 1, ReviewStatus.REJECTED);

        PronunciationDictionary.upsert(approved);

        assertEquals(ReviewStatus.REJECTED, PronunciationDictionary.snapshot()
                .find("public:station.mtr:12345", Locale.JAPAN).orElseThrow().reviewStatus());
    }

    private static PronunciationEntry entry(int revision, String reading) {
        return new PronunciationEntry("public:station.mtr:12345", Locale.JAPAN, "日本橋", reading,
                PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of("accent", 1),
                revision, ReviewStatus.APPROVED);
    }

    private static SpeechCatalogEntry assetAtRevision(int revision) {
        String hash = "d".repeat(64);
        return new SpeechCatalogEntry(new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                "public:station.mtr:12345", revision, 1), "abs-speech:sha256:" + hash, hash,
                SpeechGranularity.PHRASE, SpeechAssetStatus.APPROVED, SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.of(ManualProductionStatus.IMPORTED), NOW.minusSeconds(60), Map.of());
    }
}
