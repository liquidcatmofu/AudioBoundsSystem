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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** World-scoped pronunciation dictionary persisted as atomic snapshots. */
public final class PronunciationDictionary {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Path snapshotPath;
    private static PronunciationDictionarySnapshot current = PronunciationDictionarySnapshot.empty();
    private static Clock clock = Clock.systemUTC();

    private PronunciationDictionary() {}

    public static synchronized void init(Path worldRoot) throws IOException {
        snapshotPath = worldRoot.resolve("abs_speech").resolve("pronunciation-dictionary.json")
                .toAbsolutePath().normalize();
        current = Files.exists(snapshotPath) ? decode(Files.readString(snapshotPath, StandardCharsets.UTF_8))
                : PronunciationDictionarySnapshot.empty();
    }

    public static synchronized PronunciationDictionarySnapshot snapshot() {
        ensureInitialized();
        return current;
    }

    /** Catalog invalidation is committed first so a later dictionary write failure is conservative. */
    public static synchronized PronunciationDictionarySnapshot upsert(PronunciationEntry replacement)
            throws IOException {
        ensureInitialized();
        PronunciationEntry previous = current.find(replacement.semanticId(), replacement.locale()).orElse(null);
        if (previous != null && replacement.revision() < previous.revision()) {
            throw new IllegalArgumentException("pronunciation revision cannot move backwards");
        }
        if (previous != null && replacement.revision() == previous.revision()
                && !synthesisEquivalent(previous, replacement)) {
            throw new IllegalArgumentException("changed pronunciation content requires a new revision");
        }
        if (previous != null && replacement.equals(previous)) return current;
        if (SpeechCatalog.isInitialized() && (previous == null || replacement.revision() > previous.revision())) {
            SpeechCatalog.markOlderPronunciationsStale(
                    replacement.semanticId(), replacement.locale(), replacement.revision());
        }
        Map<String, PronunciationEntry> entries = new LinkedHashMap<>();
        current.entries().forEach(entry -> entries.put(
                PronunciationDictionarySnapshot.identity(entry.semanticId(), entry.locale()), entry));
        entries.put(PronunciationDictionarySnapshot.identity(replacement.semanticId(), replacement.locale()), replacement);
        PronunciationDictionarySnapshot proposed = new PronunciationDictionarySnapshot(
                PronunciationDictionarySnapshot.CURRENT_SCHEMA_VERSION, current.revision() + 1,
                Instant.now(clock), new ArrayList<>(entries.values()));
        AtomicFiles.writeString(snapshotPath, encode(proposed), StandardCharsets.UTF_8);
        current = proposed;
        return proposed;
    }

    static synchronized void resetForTests(Clock testClock) {
        snapshotPath = null;
        current = PronunciationDictionarySnapshot.empty();
        clock = testClock;
    }

    private static void ensureInitialized() {
        if (snapshotPath == null) throw new IllegalStateException("pronunciation dictionary is not initialized");
    }

    private static boolean synthesisEquivalent(PronunciationEntry left, PronunciationEntry right) {
        return left.reading().equals(right.reading())
                && left.strategy() == right.strategy()
                && left.providerNotation().equals(right.providerNotation())
                && left.providerOverrides().equals(right.providerOverrides());
    }

    private static String encode(PronunciationDictionarySnapshot snapshot) {
        SnapshotJson json = new SnapshotJson();
        json.schemaVersion = snapshot.schemaVersion();
        json.revision = snapshot.revision();
        json.updatedAt = snapshot.updatedAt().toString();
        json.entries = snapshot.entries().stream().map(entry -> {
            EntryJson item = new EntryJson();
            item.semanticId = entry.semanticId();
            item.locale = entry.locale().toLanguageTag();
            item.displayText = entry.displayText();
            item.reading = entry.reading();
            item.strategy = entry.strategy().name();
            item.providerNotation = entry.providerNotation();
            item.providerOverrides = entry.providerOverrides();
            item.revision = entry.revision();
            item.reviewStatus = entry.reviewStatus().name();
            return item;
        }).toList();
        return GSON.toJson(json);
    }

    private static PronunciationDictionarySnapshot decode(String content) throws IOException {
        try {
            SnapshotJson json = GSON.fromJson(content, SnapshotJson.class);
            if (json == null || json.entries == null) throw new IllegalArgumentException("missing entries");
            List<PronunciationEntry> entries = json.entries.stream().map(item -> new PronunciationEntry(
                    item.semanticId, Locale.forLanguageTag(item.locale), item.displayText, item.reading,
                    PronunciationStrategy.valueOf(item.strategy), item.providerNotation, item.providerOverrides,
                    item.revision, ReviewStatus.valueOf(item.reviewStatus))).toList();
            return new PronunciationDictionarySnapshot(json.schemaVersion, json.revision,
                    Instant.parse(json.updatedAt), entries);
        } catch (JsonParseException | IllegalArgumentException | NullPointerException e) {
            throw new IOException("Invalid pronunciation dictionary snapshot", e);
        }
    }

    private static final class SnapshotJson {
        int schemaVersion;
        long revision;
        String updatedAt;
        List<EntryJson> entries;
    }

    private static final class EntryJson {
        String semanticId;
        String locale;
        String displayText;
        String reading;
        String strategy;
        String providerNotation;
        Map<String, Object> providerOverrides;
        int revision;
        String reviewStatus;
    }
}
