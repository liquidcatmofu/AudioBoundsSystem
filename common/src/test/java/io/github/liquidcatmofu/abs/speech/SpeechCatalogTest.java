package io.github.liquidcatmofu.abs.speech;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpeechCatalogTest {
    private static final Instant NOW = Instant.parse("2026-08-04T12:00:00Z");

    @TempDir
    Path worldRoot;

    @Test
    void commitsAndReloadsOneAtomicSnapshot() throws Exception {
        SpeechCatalog.resetForTests(Clock.fixed(NOW, ZoneOffset.UTC));
        SpeechCatalog.init(worldRoot);
        SpeechCatalogEntry entry = entry(SpeechAssetOrigin.LIVE_SYNTHESIS, Optional.empty());

        SpeechCatalogSnapshot committed = SpeechCatalog.commit(List.of(entry));

        assertEquals(1, committed.revision());
        assertEquals(NOW, committed.updatedAt());
        assertEquals(entry, committed.find(entry.key()).orElseThrow());
        SpeechCatalog.resetForTests(Clock.fixed(NOW, ZoneOffset.UTC));
        SpeechCatalog.init(worldRoot);
        assertEquals(committed, SpeechCatalog.snapshot());
        assertTrue(Files.readString(worldRoot.resolve("abs_speech/management-state.json"), StandardCharsets.UTF_8)
                .contains("\"keyFormatVersion\": 1"));
    }

    @Test
    void rejectsTamperedCanonicalKeyId() throws Exception {
        SpeechCatalog.resetForTests(Clock.fixed(NOW, ZoneOffset.UTC));
        SpeechCatalog.init(worldRoot);
        SpeechCatalog.commit(List.of(entry(SpeechAssetOrigin.LIVE_SYNTHESIS, Optional.empty())));
        Path file = worldRoot.resolve("abs_speech/management-state.json");
        String json = Files.readString(file, StandardCharsets.UTF_8)
                .replaceFirst("\"keyId\": \"[0-9a-f]{64}\"", "\"keyId\": \""
                        + "0".repeat(64) + "\"");
        Files.writeString(file, json, StandardCharsets.UTF_8);

        SpeechCatalog.resetForTests(Clock.fixed(NOW, ZoneOffset.UTC));
        assertThrows(IOException.class, () -> SpeechCatalog.init(worldRoot));
    }

    @Test
    void synthesizedEntryCannotReceiveManualWorkflowState() {
        assertThrows(IllegalArgumentException.class,
                () -> entry(SpeechAssetOrigin.BATCH_SYNTHESIS, Optional.of(ManualProductionStatus.IMPORTED)));
    }

    @Test
    void assetIdMustIdentifyTheDeclaredContentHash() {
        SpeechCatalogEntry valid = entry(SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.of(ManualProductionStatus.IMPORTED));
        assertThrows(IllegalArgumentException.class, () -> new SpeechCatalogEntry(
                valid.key(), "abs-speech:sha256:" + "b".repeat(64), valid.contentHash(),
                valid.granularity(), valid.status(), valid.origin(), valid.manualProductionStatus(),
                valid.createdAt(), valid.metadata()));
    }

    private static SpeechCatalogEntry entry(SpeechAssetOrigin origin,
            Optional<ManualProductionStatus> manualStatus) {
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                "public:station.mtr:12345", 3, 2);
        String hash = "a".repeat(64);
        return new SpeechCatalogEntry(key, "abs-speech:sha256:" + hash, hash,
                SpeechGranularity.PHRASE, SpeechAssetStatus.AVAILABLE, origin, manualStatus,
                NOW.minusSeconds(60), Map.of("provider", "test"));
    }
}
