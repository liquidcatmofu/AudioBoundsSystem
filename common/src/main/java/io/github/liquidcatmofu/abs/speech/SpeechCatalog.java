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
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Catalog view backed by the world's unified atomic management snapshot. */
public final class SpeechCatalog {
    private static final SpeechActorRef SYSTEM_ACTOR = new SpeechActorRef(
            SpeechActorType.SYSTEM, "abs", "speech-catalog");
    private static Clock clock = Clock.systemUTC();

    private SpeechCatalog() {}

    public static synchronized void init(Path worldRoot) throws IOException {
        ManagementState.init(worldRoot);
    }

    public static synchronized SpeechCatalogSnapshot snapshot() {
        return ManagementState.snapshot().content().catalog();
    }

    public static synchronized boolean isInitialized() {
        return ManagementState.isInitialized();
    }

    public static synchronized SpeechCatalogSnapshot commit(Collection<SpeechCatalogEntry> entries)
            throws IOException {
        SpeechCatalogSnapshot current = snapshot();
        SpeechCatalogSnapshot proposed = new SpeechCatalogSnapshot(
                SpeechCatalogSnapshot.CURRENT_SCHEMA_VERSION,
                SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION,
                current.revision() + 1,
                Instant.now(clock),
                new ArrayList<>(entries));
        ManagementState.transact(SYSTEM_ACTOR, GlobalAuthorizationScope.INSTANCE,
                "catalog.replace", "catalog", Map.of("entryCount", Integer.toString(proposed.entries().size())),
                content -> replaceCatalog(content, proposed));
        return proposed;
    }

    public static synchronized SpeechCatalogSnapshot markOlderPronunciationsStale(
            String semanticId, Locale locale, int currentPronunciationRevision) throws IOException {
        SpeechCatalogSnapshot current = snapshot();
        List<SpeechCatalogEntry> updated = staleEntries(
                current, semanticId, locale, currentPronunciationRevision);
        return updated.equals(current.entries()) ? current : commit(updated);
    }

    public static synchronized boolean updateStatus(String persistenceId, SpeechAssetStatus status)
            throws IOException {
        return updateStatus(persistenceId, status, null);
    }

    public static synchronized boolean updateStatus(String persistenceId, SpeechAssetStatus status,
                                                    SpeechReviewProvenance reviewProvenance)
            throws IOException {
        if (persistenceId == null || !persistenceId.matches("[0-9a-f]{64}") || status == null) {
            throw new IllegalArgumentException("invalid Catalog status update");
        }
        SpeechCatalogSnapshot current = snapshot();
        List<SpeechCatalogEntry> updated = new ArrayList<>();
        boolean found = false;
        boolean changed = false;
        for (SpeechCatalogEntry entry : current.entries()) {
            if (entry.persistenceId().equals(persistenceId)) {
                found = true;
                java.util.Optional<SpeechReviewProvenance> provenance = reviewProvenance == null
                        ? entry.reviewProvenance() : java.util.Optional.of(reviewProvenance);
                if (entry.status() != status || !entry.reviewProvenance().equals(provenance)) {
                    entry = new SpeechCatalogEntry(entry.key(), entry.absAudioAssetId(), entry.contentHash(),
                            entry.granularity(), status, entry.origin(), entry.manualProductionStatus(),
                            entry.createdAt(), entry.metadata(),
                            provenance);
                    changed = true;
                }
            }
            updated.add(entry);
        }
        if (changed) commit(updated);
        return found;
    }

    static synchronized void resetForTests(Clock testClock) {
        clock = testClock;
        ManagementState.resetForTests(testClock);
    }

    static List<SpeechCatalogEntry> staleEntries(SpeechCatalogSnapshot catalog,
                                                  String semanticId,
                                                  Locale locale,
                                                  int currentPronunciationRevision) {
        List<SpeechCatalogEntry> updated = new ArrayList<>();
        for (SpeechCatalogEntry entry : catalog.entries()) {
            if (entry.key().semanticId().equals(semanticId)
                    && entry.key().locale().equals(locale)
                    && entry.key().pronunciationRevision() < currentPronunciationRevision
                    && entry.status() != SpeechAssetStatus.STALE) {
                entry = new SpeechCatalogEntry(entry.key(), entry.absAudioAssetId(), entry.contentHash(),
                        entry.granularity(), SpeechAssetStatus.STALE, entry.origin(),
                        entry.manualProductionStatus(), entry.createdAt(), entry.metadata(),
                        entry.reviewProvenance());
            }
            updated.add(entry);
        }
        return List.copyOf(updated);
    }

    static ManagementStateContent replaceCatalog(ManagementStateContent content,
                                                  SpeechCatalogSnapshot catalog) {
        return new ManagementStateContent(content.organizations(), content.memberships(), content.grants(),
                content.ownershipTransfers(), catalog, content.pronunciationDictionary());
    }
}
