package io.github.liquidcatmofu.abs.speech;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import io.github.liquidcatmofu.abs.io.AtomicFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** World-scoped Catalog with one atomic snapshot replacement per commit. */
public final class SpeechCatalog {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Path snapshotPath;
    private static SpeechCatalogSnapshot current = SpeechCatalogSnapshot.empty();
    private static Clock clock = Clock.systemUTC();

    private SpeechCatalog() {}

    public static synchronized void init(Path worldRoot) throws IOException {
        snapshotPath = worldRoot.resolve("abs_speech").resolve("catalog.json").toAbsolutePath().normalize();
        current = Files.exists(snapshotPath) ? decode(Files.readString(snapshotPath, StandardCharsets.UTF_8))
                : SpeechCatalogSnapshot.empty();
    }

    public static synchronized SpeechCatalogSnapshot snapshot() {
        ensureInitialized();
        return current;
    }

    public static synchronized boolean isInitialized() {
        return snapshotPath != null;
    }

    public static synchronized SpeechCatalogSnapshot commit(Collection<SpeechCatalogEntry> entries)
            throws IOException {
        ensureInitialized();
        SpeechCatalogSnapshot proposed = new SpeechCatalogSnapshot(
                SpeechCatalogSnapshot.CURRENT_SCHEMA_VERSION,
                SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION,
                current.revision() + 1,
                Instant.now(clock),
                new ArrayList<>(entries));
        AtomicFiles.writeString(snapshotPath, encode(proposed), StandardCharsets.UTF_8);
        current = proposed;
        return proposed;
    }

    public static synchronized SpeechCatalogSnapshot markOlderPronunciationsStale(
            String semanticId, Locale locale, int currentPronunciationRevision) throws IOException {
        ensureInitialized();
        List<SpeechCatalogEntry> updated = new ArrayList<>();
        boolean changed = false;
        for (SpeechCatalogEntry entry : current.entries()) {
            boolean shouldBecomeStale = entry.key().semanticId().equals(semanticId)
                    && entry.key().locale().equals(locale)
                    && entry.key().pronunciationRevision() < currentPronunciationRevision
                    && entry.status() != SpeechAssetStatus.STALE;
            if (shouldBecomeStale) {
                entry = new SpeechCatalogEntry(entry.key(), entry.absAudioAssetId(), entry.contentHash(),
                        entry.granularity(), SpeechAssetStatus.STALE, entry.origin(),
                        entry.manualProductionStatus(), entry.createdAt(), entry.metadata());
                changed = true;
            }
            updated.add(entry);
        }
        return changed ? commit(updated) : current;
    }

    public static synchronized boolean updateStatus(String persistenceId, SpeechAssetStatus status)
            throws IOException {
        ensureInitialized();
        if (persistenceId == null || !persistenceId.matches("[0-9a-f]{64}") || status == null) {
            throw new IllegalArgumentException("invalid Catalog status update");
        }
        List<SpeechCatalogEntry> updated = new ArrayList<>();
        boolean found = false;
        boolean changed = false;
        for (SpeechCatalogEntry entry : current.entries()) {
            if (entry.persistenceId().equals(persistenceId)) {
                found = true;
                if (entry.status() != status) {
                    entry = new SpeechCatalogEntry(entry.key(), entry.absAudioAssetId(), entry.contentHash(),
                            entry.granularity(), status, entry.origin(), entry.manualProductionStatus(),
                            entry.createdAt(), entry.metadata());
                    changed = true;
                }
            }
            updated.add(entry);
        }
        if (changed) commit(updated);
        return found;
    }

    static synchronized void resetForTests(Clock testClock) {
        snapshotPath = null;
        current = SpeechCatalogSnapshot.empty();
        clock = testClock;
    }

    private static void ensureInitialized() {
        if (snapshotPath == null) throw new IllegalStateException("speech catalog is not initialized");
    }

    private static String encode(SpeechCatalogSnapshot snapshot) {
        SnapshotJson json = new SnapshotJson();
        json.schemaVersion = snapshot.schemaVersion();
        json.keyFormatVersion = snapshot.keyFormatVersion();
        json.revision = snapshot.revision();
        json.updatedAt = snapshot.updatedAt().toString();
        json.entries = snapshot.entries().stream().map(SpeechCatalog::encodeEntry).toList();
        return GSON.toJson(json);
    }

    private static EntryJson encodeEntry(SpeechCatalogEntry entry) {
        EntryJson json = new EntryJson();
        json.keyId = entry.persistenceId();
        json.voiceProfile = entry.key().voiceProfile().value();
        json.locale = entry.key().locale().toLanguageTag();
        json.semanticId = entry.key().semanticId();
        json.pronunciationRevision = entry.key().pronunciationRevision();
        json.synthesisProfileRevision = entry.key().synthesisProfileRevision();
        json.absAudioAssetId = entry.absAudioAssetId();
        json.contentHash = entry.contentHash();
        json.granularity = entry.granularity().name();
        json.status = entry.status().name();
        json.origin = entry.origin().name();
        json.manualProductionStatus = entry.manualProductionStatus().map(Enum::name).orElse(null);
        json.createdAt = entry.createdAt().toString();
        json.metadata = new LinkedHashMap<>(entry.metadata());
        return json;
    }

    private static SpeechCatalogSnapshot decode(String content) throws IOException {
        try {
            SnapshotJson json = GSON.fromJson(content, SnapshotJson.class);
            if (json == null || json.entries == null) throw new IllegalArgumentException("missing catalog entries");
            List<SpeechCatalogEntry> entries = new ArrayList<>();
            for (EntryJson item : json.entries) entries.add(decodeEntry(item));
            return new SpeechCatalogSnapshot(json.schemaVersion, json.keyFormatVersion, json.revision,
                    Instant.parse(json.updatedAt), entries);
        } catch (JsonParseException | IllegalArgumentException | NullPointerException e) {
            throw new IOException("Invalid speech Catalog snapshot", e);
        }
    }

    private static SpeechCatalogEntry decodeEntry(EntryJson json) {
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId(json.voiceProfile),
                Locale.forLanguageTag(json.locale), json.semanticId,
                json.pronunciationRevision, json.synthesisProfileRevision);
        if (!SpeechAssetKeyCanonicalizer.persistenceId(key).equals(json.keyId)) {
            throw new IllegalArgumentException("catalog key ID does not match canonical fields");
        }
        Optional<ManualProductionStatus> manual = json.manualProductionStatus == null
                ? Optional.empty() : Optional.of(ManualProductionStatus.valueOf(json.manualProductionStatus));
        return new SpeechCatalogEntry(key, json.absAudioAssetId, json.contentHash,
                SpeechGranularity.valueOf(json.granularity), SpeechAssetStatus.valueOf(json.status),
                SpeechAssetOrigin.valueOf(json.origin), manual, Instant.parse(json.createdAt), json.metadata);
    }

    private static final class SnapshotJson {
        int schemaVersion;
        int keyFormatVersion;
        long revision;
        String updatedAt;
        List<EntryJson> entries;
    }

    private static final class EntryJson {
        String keyId;
        String voiceProfile;
        String locale;
        String semanticId;
        int pronunciationRevision;
        int synthesisProfileRevision;
        String absAudioAssetId;
        String contentHash;
        String granularity;
        String status;
        String origin;
        String manualProductionStatus;
        String createdAt;
        Map<String, String> metadata;
    }
}
