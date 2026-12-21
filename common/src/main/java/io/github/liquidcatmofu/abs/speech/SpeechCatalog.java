package io.github.liquidcatmofu.abs.speech;

import io.github.liquidcatmofu.abs.authorization.AuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.ManagementStateContent;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.SpeechResourceAuthorization;
import io.github.liquidcatmofu.abs.authorization.SpeechScope;

import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.authorization.SpeechAuditEvent;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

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

    /**
     * Trusted internal registration/update path. Incoming entries are appended as deltas; an
     * existing key is never overwritten by a possibly stale caller snapshot.
     */
    public static SpeechCatalogSnapshot commit(Collection<SpeechCatalogEntry> entries)
            throws IOException {
        if (entries == null) throw new IllegalArgumentException("catalog entries are required");
        List<SpeechCatalogEntry> incoming = new ArrayList<>(entries);
        for (SpeechCatalogEntry entry : incoming) {
            if (entry == null) throw new IllegalArgumentException("catalog entry is required");
        }
        SpeechScope auditScope = commonScope(incoming);
        AuthorizationScope auditAuthorizationScope = auditScope == null
                ? GlobalAuthorizationScope.INSTANCE
                : SpeechResourceAuthorization.speechScope(auditScope);
        try {
            ManagementState.transact(SYSTEM_ACTOR, auditAuthorizationScope,
                    "catalog.register", "catalog",
                    Map.of("entryCount", Integer.toString(incoming.size())),
                    content -> mergeIncoming(content, incoming));
        } catch (NoCatalogChange ignored) {
            return snapshot();
        }
        return snapshot();
    }

    public static SpeechCatalogSnapshot markOlderPronunciationsStale(
            String semanticId, Locale locale, int currentPronunciationRevision) throws IOException {
        if (semanticId == null || locale == null) throw new IllegalArgumentException("identity fields are required");
        try {
            ManagementState.transact(SYSTEM_ACTOR, scopeOrGlobal(semanticId),
                    "catalog.stale", semanticId,
                    Map.of("locale", locale.toLanguageTag(),
                            "pronunciationRevision", Integer.toString(currentPronunciationRevision)),
                    content -> {
                        SpeechCatalogSnapshot latest = content.catalog();
                        List<SpeechCatalogEntry> updated = staleEntries(
                                latest, semanticId, locale, currentPronunciationRevision);
                        if (updated.equals(latest.entries())) throw new NoCatalogChange();
                        if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
                            throw new IllegalArgumentException("unscoped legacy semantic id is OP recovery only");
                        }
                        SpeechScope scope = SpeechResourceAuthorization.requireKnownScope(content, semanticId);
                        SpeechResourceAuthorization.requireMutableLifecycle(content, scope);
                        SpeechCatalogSnapshot proposed = new SpeechCatalogSnapshot(
                                SpeechCatalogSnapshot.CURRENT_SCHEMA_VERSION,
                                SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION,
                                latest.revision() + 1,
                                Instant.now(clock),
                                new ArrayList<>(updated));
                        return content.withCatalog(proposed);
                    });
        } catch (NoCatalogChange ignored) {
            return snapshot();
        }
        return snapshot();
    }

    public static boolean updateStatus(String persistenceId, SpeechAssetStatus status)
            throws IOException {
        return updateStatus(persistenceId, status, null);
    }

    /** Trusted internal/system status update. User review uses {@link #review}. */
    public static boolean updateStatus(String persistenceId, SpeechAssetStatus status,
                                       SpeechReviewProvenance reviewProvenance)
            throws IOException {
        if (persistenceId == null || !persistenceId.matches("[0-9a-f]{64}") || status == null) {
            throw new IllegalArgumentException("invalid Catalog status update");
        }
        SpeechCatalogEntry observed = snapshot().findByPersistenceId(persistenceId).orElse(null);
        if (observed == null) return false;
        String semanticId = observed.key().semanticId();
        if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
            throw new IllegalArgumentException("unscoped legacy semantic id is OP recovery only");
        }
        SpeechScope scope = SpeechResourceAuthorization.requireKnownScope(
                ManagementState.snapshot().content(), semanticId);
        try {
            ManagementState.transact(SYSTEM_ACTOR, SpeechResourceAuthorization.speechScope(scope),
                    "catalog.status.system", persistenceId,
                    Map.of("semanticId", semanticId, "status", status.name()),
                    content -> {
                        SpeechResourceAuthorization.requireMutableLifecycle(content, scope);
                        SpeechCatalogSnapshot latest = content.catalog();
                        List<SpeechCatalogEntry> updated = new ArrayList<>();
                        boolean found = false;
                        boolean changed = false;
                        for (SpeechCatalogEntry entry : latest.entries()) {
                            if (entry.persistenceId().equals(persistenceId)) {
                                found = true;
                                if (!entry.equals(observed)) {
                                    throw new SpeechManagementConflict("catalog entry changed");
                                }
                                if (status != SpeechAssetStatus.INVALID && status != SpeechAssetStatus.STALE) {
                                    requireCurrentPronunciation(content, entry.key());
                                }
                                Optional<SpeechReviewProvenance> provenance = reviewProvenance == null
                                        ? entry.reviewProvenance() : Optional.of(reviewProvenance);
                                if (entry.status() != status || !entry.reviewProvenance().equals(provenance)) {
                                    entry = copyEntry(entry, entry.key(), status, provenance);
                                    changed = true;
                                }
                            }
                            updated.add(entry);
                        }
                        if (!found) throw new SpeechResourceNotFoundException();
                        if (!changed) throw new NoCatalogChange();
                        SpeechCatalogSnapshot proposed = new SpeechCatalogSnapshot(
                                SpeechCatalogSnapshot.CURRENT_SCHEMA_VERSION,
                                SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION,
                                latest.revision() + 1,
                                Instant.now(clock),
                                updated);
                        return content.withCatalog(proposed);
                    });
        } catch (NoCatalogChange ignored) {
            return true;
        } catch (SpeechResourceNotFoundException gone) {
            return false;
        }
        return true;
    }

    /** Direct service overload using a fixed trusted context (tests/trusted callers). */
    public static SpeechCatalogSnapshot register(
            SpeechCatalogEntry entry, SpeechActorRef actor, boolean operator,
            Optional<SpeechScope> suppliedScope, Optional<Long> expectedCatalogRevision,
            Optional<String> reason, Instant now) throws IOException {
        return register(entry, actor, SpeechMutationGuard.fixed(actor, operator, now), suppliedScope,
                expectedCatalogRevision, false, Optional.empty(), reason);
    }

    /** Authenticated OP manual registration checked again inside the management transaction. */
    public static SpeechCatalogSnapshot register(
            SpeechCatalogEntry entry, SpeechActorRef actor, SpeechMutationGuard guard,
            Optional<SpeechScope> suppliedScope, Optional<Long> expectedCatalogRevision,
            boolean checkObserved, Optional<SpeechCatalogEntry> expectedObserved,
            Optional<String> reason) throws IOException {
        if (entry == null || actor == null || guard == null) {
            throw new IllegalArgumentException("registration fields are required");
        }
        if (SpeechResourceAuthorization.isLegacyUnscoped(entry.key().semanticId())) {
            throw new IllegalArgumentException("unscoped legacy semantic id is OP recovery only");
        }
        if (entry.status() != SpeechAssetStatus.NEEDS_REVIEW && entry.status() != SpeechAssetStatus.AVAILABLE) {
            throw new IllegalArgumentException("manual registration cannot set review or system status");
        }
        if (entry.reviewProvenance().isPresent()) {
            throw new IllegalArgumentException("manual registration cannot supply review provenance");
        }
        SpeechScope scope = SpeechResourceAuthorization.requireScoped(entry.key().semanticId()).scope();
        Map<String, String> details = new LinkedHashMap<>();
        details.put("semanticId", entry.key().semanticId());
        details.put("persistenceId", entry.persistenceId());
        details.put("status", entry.status().name());
        details.put("origin", entry.origin().name());
        reason.filter(value -> !value.isBlank()).ifPresent(value -> details.put("reason", value.strip()));
        try {
            ManagementState.transact(actor, SpeechResourceAuthorization.speechScope(scope),
                    "catalog.register", entry.persistenceId(), details,
                    content -> {
                        SpeechMutationContext context = recheck(actor, guard);
                        if (!context.operator()) {
                            throw new SecurityException("CATALOG_REGISTER_OP_ONLY: manual catalog registration requires current OP");
                        }
                        SpeechScope latestScope = SpeechResourceAuthorization.requireKnownScope(
                                content, entry.key().semanticId());
                        SpeechResourceAuthorization.requireSuppliedScope(suppliedScope, latestScope);
                        SpeechResourceAuthorization.requireMutableLifecycle(content, latestScope);
                        SpeechCatalogSnapshot latest = content.catalog();
                        if (expectedCatalogRevision.isPresent()
                                && latest.revision() != expectedCatalogRevision.get()) {
                            throw new SpeechManagementConflict("catalog revision changed");
                        }
                        SpeechCatalogEntry existing = latest.findByPersistenceId(entry.persistenceId()).orElse(null);
                        if (checkObserved && !Objects.equals(Optional.ofNullable(existing), expectedObserved)) {
                            throw new SpeechManagementConflict("catalog entry changed");
                        }
                        requireCurrentPronunciation(content, entry.key());
                        if (existing != null && existing.equals(entry)) throw new NoCatalogChange();
                        Map<String, SpeechCatalogEntry> merged = entriesById(latest);
                        merged.put(entry.persistenceId(), entry);
                        SpeechCatalogSnapshot proposed = new SpeechCatalogSnapshot(
                                SpeechCatalogSnapshot.CURRENT_SCHEMA_VERSION,
                                SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION,
                                latest.revision() + 1,
                                context.now(),
                                new ArrayList<>(merged.values()));
                        return content.withCatalog(proposed);
                    });
        } catch (NoCatalogChange ignored) {
            return snapshot();
        }
        return snapshot();
    }

    /** A targeted audit event distinguishes replacements even when the bytes revert to an earlier hash.
     * Entries created by the original batch writer have no per-key event until first changed. */
    public static String reviewGeneration(SpeechCatalogEntry entry, List<SpeechAuditEvent> events) {
        String key = entry.persistenceId();
        for (int i = events.size() - 1; i >= 0; i--) {
            var event = events.get(i);
            if (event.targetId().equals(key) && event.action().startsWith("catalog.")) {
                return reviewGeneration(entry, event.eventId().toString());
            }
        }
        return reviewGeneration(entry, "");
    }

    public static String reviewGeneration(SpeechCatalogEntry entry, String lastEventId) {
        String identity = entry.persistenceId() + ":" + entry.contentHash() + ":" + lastEventId;
        return AudioContent.sha256(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** Direct service overload using a fixed trusted context (tests/trusted callers). */
    public static SpeechCatalogSnapshot review(
            String persistenceId, String expectedGeneration, SpeechAssetStatus decision, SpeechActorRef actor, boolean operator,
            Optional<SpeechScope> suppliedScope, Optional<Long> expectedCatalogRevision,
            Optional<String> reason, Instant now) throws IOException {
        SpeechCatalogEntry observed = snapshot().findByPersistenceId(persistenceId).orElse(null);
        if (observed == null) throw new SpeechResourceNotFoundException();
        return review(persistenceId, expectedGeneration, decision, actor, SpeechMutationGuard.fixed(actor, operator, now),
                suppliedScope, expectedCatalogRevision, true, Optional.of(observed), reason);
    }

    /** Reviewer decision on a pending Catalog entry. Only NEEDS_REVIEW -> APPROVED/REJECTED. */
    public static SpeechCatalogSnapshot review(
            String persistenceId, String expectedGeneration, SpeechAssetStatus decision, SpeechActorRef actor,
            SpeechMutationGuard guard, Optional<SpeechScope> suppliedScope,
            Optional<Long> expectedCatalogRevision, boolean checkObserved,
            Optional<SpeechCatalogEntry> expectedObserved, Optional<String> reason)
            throws IOException {
        if (persistenceId == null || !persistenceId.matches("[0-9a-f]{64}")
                || decision == null || actor == null || guard == null) {
            throw new IllegalArgumentException("review fields are required");
        }
        if (decision != SpeechAssetStatus.APPROVED && decision != SpeechAssetStatus.REJECTED) {
            throw new IllegalArgumentException("review decision must be APPROVED or REJECTED");
        }
        SpeechCatalogEntry admission = checkObserved
                ? expectedObserved.orElseThrow(SpeechResourceNotFoundException::new)
                : snapshot().findByPersistenceId(persistenceId).orElseThrow(SpeechResourceNotFoundException::new);
        String semanticId = admission.key().semanticId();
        if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
            throw new IllegalArgumentException("unscoped legacy semantic id is OP recovery only");
        }
        SpeechScope scope = SpeechResourceAuthorization.requireScoped(semanticId).scope();
        Map<String, String> details = new LinkedHashMap<>();
        details.put("semanticId", semanticId);
        details.put("previousStatus", admission.status().name());
        details.put("status", decision.name());
        reason.filter(value -> !value.isBlank()).ifPresent(value -> details.put("reason", value.strip()));
        try {
            ManagementState.transact(actor, SpeechResourceAuthorization.speechScope(scope),
                    decision == SpeechAssetStatus.APPROVED
                            ? "catalog.review.approved" : "catalog.review.rejected",
                    persistenceId, details,
                    content -> {
                        SpeechMutationContext context = recheck(actor, guard);
                        SpeechScope latestScope = SpeechResourceAuthorization.requireKnownScope(content, semanticId);
                        SpeechResourceAuthorization.requireMutableLifecycle(content, latestScope);
                        SpeechResourceAuthorization.requirePermission(content, context.actor(), context.operator(),
                                latestScope, SpeechPermission.CATALOG_REVIEW, context.now());
                        SpeechResourceAuthorization.requireSuppliedScope(suppliedScope, latestScope);
                        SpeechCatalogSnapshot latest = content.catalog();
                        if (expectedCatalogRevision.isPresent()
                                && latest.revision() != expectedCatalogRevision.get()) {
                            throw new SpeechManagementConflict("catalog revision changed");
                        }
                        SpeechCatalogEntry current = latest.findByPersistenceId(persistenceId).orElse(null);
                        if (current == null) throw new SpeechManagementConflict("catalog entry not found");
                        if (checkObserved && !Objects.equals(Optional.ofNullable(current), expectedObserved)) {
                            throw new SpeechManagementConflict("catalog entry changed");
                        }
                        requireCurrentPronunciation(content, current.key());
                        if (expectedGeneration == null || !expectedGeneration.equals(
                                reviewGeneration(current, ManagementState.snapshot().auditEvents()))) {
                            throw new SpeechManagementConflict("review requires the viewed Catalog generation");
                        }
                        if (current.status() != SpeechAssetStatus.NEEDS_REVIEW) {
                            throw new SpeechManagementConflict(
                                    "catalog entry is not awaiting review: " + current.status());
                        }
                        SpeechReviewProvenance provenance = new SpeechReviewProvenance(
                                context.actor(), SpeechResourceAuthorization.speechScope(latestScope),
                                context.now(), reason);
                        SpeechCatalogEntry updated = copyEntry(current, current.key(), decision,
                                Optional.of(provenance));
                        List<SpeechCatalogEntry> entries = new ArrayList<>();
                        for (SpeechCatalogEntry entry : latest.entries()) {
                            entries.add(entry.persistenceId().equals(persistenceId) ? updated : entry);
                        }
                        SpeechCatalogSnapshot proposed = new SpeechCatalogSnapshot(
                                SpeechCatalogSnapshot.CURRENT_SCHEMA_VERSION,
                                SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION,
                                latest.revision() + 1,
                                context.now(),
                                entries);
                        return content.withCatalog(proposed);
                    });
        } catch (SpeechResourceNotFoundException gone) {
            throw new SpeechManagementConflict("catalog entry not found");
        }
        return snapshot();
    }

    /** Direct service overload using a fixed trusted context (tests/trusted callers). */
    public static SpeechCatalogSnapshot recoverLegacyStatus(
            String persistenceId, SpeechAssetStatus status, SpeechActorRef actor, boolean operator,
            Optional<Long> expectedCatalogRevision, Optional<String> reason, Instant now) throws IOException {
        SpeechCatalogEntry observed = snapshot().findByPersistenceId(persistenceId).orElse(null);
        if (observed == null) throw new SpeechResourceNotFoundException();
        return recoverLegacyStatus(persistenceId, status, actor,
                SpeechMutationGuard.fixed(actor, operator, now), expectedCatalogRevision,
                false, Optional.of(observed), reason);
    }

    /** Separate OP recovery path for an unscoped legacy entry; identity and hashes are unchanged. */
    public static SpeechCatalogSnapshot recoverLegacyStatus(
            String persistenceId, SpeechAssetStatus status, SpeechActorRef actor,
            SpeechMutationGuard guard, Optional<Long> expectedCatalogRevision,
            boolean checkObserved, Optional<SpeechCatalogEntry> expectedObserved,
            Optional<String> reason) throws IOException {
        if (persistenceId == null || !persistenceId.matches("[0-9a-f]{64}")
                || status == null || actor == null || guard == null) {
            throw new IllegalArgumentException("legacy recovery fields are required");
        }
        Map<String, String> details = new LinkedHashMap<>();
        details.put("status", status.name());
        details.put("legacyUnscoped", "true");
        details.put("operatorOverride", "true");
        reason.filter(value -> !value.isBlank()).ifPresent(value -> details.put("reason", value.strip()));
        try {
            ManagementState.transact(actor, GlobalAuthorizationScope.INSTANCE,
                    "catalog.legacy.recovery", persistenceId, details,
                    content -> {
                        SpeechMutationContext context = recheck(actor, guard);
                        if (!context.operator()) {
                            throw new SecurityException("OPERATOR_REQUIRED: legacy recovery requires current OP");
                        }
                        SpeechCatalogSnapshot latest = content.catalog();
                        if (expectedCatalogRevision.isPresent()
                                && latest.revision() != expectedCatalogRevision.get()) {
                            throw new SpeechManagementConflict("catalog revision changed");
                        }
                        SpeechCatalogEntry current = latest.findByPersistenceId(persistenceId).orElse(null);
                        if (current == null) throw new SpeechManagementConflict("catalog entry not found");
                        if (checkObserved && !Objects.equals(Optional.ofNullable(current), expectedObserved)) {
                            throw new SpeechManagementConflict("catalog entry changed");
                        }
                        if (!SpeechResourceAuthorization.isLegacyUnscoped(current.key().semanticId())) {
                            throw new IllegalArgumentException("entry is not unscoped legacy data");
                        }
                        SpeechReviewProvenance provenance = new SpeechReviewProvenance(
                                context.actor(), GlobalAuthorizationScope.INSTANCE, context.now(), reason);
                        SpeechCatalogEntry updated = copyEntry(current, current.key(), status,
                                Optional.of(provenance));
                        List<SpeechCatalogEntry> entries = new ArrayList<>();
                        for (SpeechCatalogEntry entry : latest.entries()) {
                            entries.add(entry.persistenceId().equals(persistenceId) ? updated : entry);
                        }
                        SpeechCatalogSnapshot proposed = new SpeechCatalogSnapshot(
                                SpeechCatalogSnapshot.CURRENT_SCHEMA_VERSION,
                                SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION,
                                latest.revision() + 1,
                                context.now(),
                                entries);
                        return content.withCatalog(proposed);
                    });
        } catch (SpeechResourceNotFoundException gone) {
            throw new SpeechManagementConflict("catalog entry not found");
        }
        return snapshot();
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
                entry = copyEntry(entry, entry.key(), SpeechAssetStatus.STALE, entry.reviewProvenance());
            }
            updated.add(entry);
        }
        return List.copyOf(updated);
    }

    static ManagementStateContent replaceCatalog(ManagementStateContent content,
                                                  SpeechCatalogSnapshot catalog) {
        return content.withCatalog(catalog);
    }

    // A generation prepared before a dictionary edit must not reintroduce an obsolete candidate.
    private static void requireCurrentPronunciation(ManagementStateContent content, SpeechAssetKey key) {
        var pronunciation = content.pronunciationDictionary().find(key.semanticId(), key.locale());
        if (pronunciation.isPresent() && key.pronunciationRevision() < pronunciation.get().revision()) {
            throw new SpeechManagementConflict("pronunciation revision advanced");
        }
    }

    private static ManagementStateContent mergeIncoming(ManagementStateContent content,
                                                         List<SpeechCatalogEntry> incoming) {
        SpeechCatalogSnapshot latest = content.catalog();
        Map<String, SpeechCatalogEntry> merged = entriesById(latest);
        boolean changed = false;
        for (SpeechCatalogEntry entry : incoming) {
            String semanticId = entry.key().semanticId();
            SpeechCatalogEntry existing = merged.get(entry.persistenceId());
            if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
                if (existing == null || !existing.equals(entry)) {
                    throw new IllegalArgumentException("unscoped legacy semantic id is OP recovery only");
                }
                continue;
            }
            SpeechScope scope = SpeechResourceAuthorization.requireKnownScope(content, semanticId);
            SpeechResourceAuthorization.requireMutableLifecycle(content, scope);
            if (existing == null) {
                requireCurrentPronunciation(content, entry.key());
                merged.put(entry.persistenceId(), entry);
                changed = true;
            }
        }
        if (!changed) throw new NoCatalogChange();
        SpeechCatalogSnapshot proposed = new SpeechCatalogSnapshot(
                SpeechCatalogSnapshot.CURRENT_SCHEMA_VERSION,
                SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION,
                latest.revision() + 1,
                Instant.now(clock),
                new ArrayList<>(merged.values()));
        return content.withCatalog(proposed);
    }

    private static SpeechMutationContext recheck(SpeechActorRef actor, SpeechMutationGuard guard) {
        SpeechMutationContext context = guard.recheck();
        if (context == null) throw new SecurityException("AUTHORIZATION_CONTEXT_REQUIRED");
        if (!context.actor().equals(actor)) throw new SecurityException("ACTOR_CHANGED");
        return context;
    }

    private static SpeechCatalogEntry copyEntry(SpeechCatalogEntry entry, SpeechAssetKey key,
                                                SpeechAssetStatus status,
                                                Optional<SpeechReviewProvenance> provenance) {
        return new SpeechCatalogEntry(key, entry.absAudioAssetId(), entry.contentHash(),
                entry.granularity(), status, entry.origin(), entry.manualProductionStatus(),
                entry.createdAt(), entry.metadata(), provenance);
    }

    private static Map<String, SpeechCatalogEntry> entriesById(SpeechCatalogSnapshot snapshot) {
        Map<String, SpeechCatalogEntry> entries = new LinkedHashMap<>();
        snapshot.entries().forEach(entry -> entries.put(entry.persistenceId(), entry));
        return entries;
    }

    private static SpeechScope commonScope(List<SpeechCatalogEntry> entries) {
        SpeechScope common = null;
        for (SpeechCatalogEntry entry : entries) {
            String semanticId = entry.key().semanticId();
            if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) continue;
            SpeechScope scope = SpeechResourceAuthorization.requireScoped(semanticId).scope();
            if (common == null) common = scope;
            else if (!common.equals(scope)) return null;
        }
        return common;
    }

    private static AuthorizationScope scopeOrGlobal(String semanticId) {
        try {
            if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) return GlobalAuthorizationScope.INSTANCE;
            return SpeechResourceAuthorization.speechScope(
                    SpeechResourceAuthorization.requireScoped(semanticId).scope());
        } catch (RuntimeException malformed) {
            return GlobalAuthorizationScope.INSTANCE;
        }
    }

    private static final class NoCatalogChange extends RuntimeException {}
}
