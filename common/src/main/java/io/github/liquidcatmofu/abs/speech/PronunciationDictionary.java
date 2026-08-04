package io.github.liquidcatmofu.abs.speech;

import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.ManagementStateContent;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pronunciation view backed by the world's unified atomic management snapshot. */
public final class PronunciationDictionary {
    private static final SpeechActorRef SYSTEM_ACTOR = new SpeechActorRef(
            SpeechActorType.SYSTEM, "abs", "pronunciation-dictionary");
    private static Clock clock = Clock.systemUTC();

    private PronunciationDictionary() {}

    public static synchronized void init(Path worldRoot) throws IOException {
        ManagementState.init(worldRoot);
    }

    public static synchronized PronunciationDictionarySnapshot snapshot() {
        return ManagementState.snapshot().content().pronunciationDictionary();
    }

    /** Pronunciation and all affected Catalog statuses are committed in the same management revision. */
    public static synchronized PronunciationDictionarySnapshot upsert(PronunciationEntry replacement)
            throws IOException {
        PronunciationDictionarySnapshot current = snapshot();
        PronunciationEntry previous = current.find(replacement.semanticId(), replacement.locale()).orElse(null);
        if (previous != null && replacement.revision() < previous.revision()) {
            throw new IllegalArgumentException("pronunciation revision cannot move backwards");
        }
        if (previous != null && replacement.revision() == previous.revision()
                && !synthesisEquivalent(previous, replacement)) {
            throw new IllegalArgumentException("changed pronunciation content requires a new revision");
        }
        if (previous != null && replacement.equals(previous)) return current;

        Map<String, PronunciationEntry> entries = new LinkedHashMap<>();
        current.entries().forEach(entry -> entries.put(
                PronunciationDictionarySnapshot.identity(entry.semanticId(), entry.locale()), entry));
        entries.put(PronunciationDictionarySnapshot.identity(replacement.semanticId(), replacement.locale()),
                replacement);
        PronunciationDictionarySnapshot proposed = new PronunciationDictionarySnapshot(
                PronunciationDictionarySnapshot.CURRENT_SCHEMA_VERSION,
                current.revision() + 1,
                Instant.now(clock),
                new ArrayList<>(entries.values()));

        ManagementState.transact(SYSTEM_ACTOR, GlobalAuthorizationScope.INSTANCE,
                "pronunciation.upsert", replacement.semanticId(),
                Map.of("locale", replacement.locale().toLanguageTag(),
                        "revision", Integer.toString(replacement.revision())),
                content -> replacePronunciation(content, proposed, replacement));
        return proposed;
    }

    static synchronized void resetForTests(Clock testClock) {
        clock = testClock;
        ManagementState.resetForTests(testClock);
    }

    private static ManagementStateContent replacePronunciation(
            ManagementStateContent content,
            PronunciationDictionarySnapshot pronunciation,
            PronunciationEntry replacement
    ) {
        SpeechCatalogSnapshot catalog = content.catalog();
        List<SpeechCatalogEntry> staleEntries = SpeechCatalog.staleEntries(catalog,
                replacement.semanticId(), replacement.locale(), replacement.revision());
        if (!staleEntries.equals(catalog.entries())) {
            catalog = new SpeechCatalogSnapshot(SpeechCatalogSnapshot.CURRENT_SCHEMA_VERSION,
                    SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION, catalog.revision() + 1,
                    pronunciation.updatedAt(), staleEntries);
        }
        return new ManagementStateContent(content.organizations(), content.memberships(), content.grants(),
                content.ownershipTransfers(), catalog, pronunciation);
    }

    private static boolean synthesisEquivalent(PronunciationEntry left, PronunciationEntry right) {
        return left.reading().equals(right.reading())
                && left.strategy() == right.strategy()
                && left.providerNotation().equals(right.providerNotation())
                && left.providerOverrides().equals(right.providerOverrides());
    }
}
