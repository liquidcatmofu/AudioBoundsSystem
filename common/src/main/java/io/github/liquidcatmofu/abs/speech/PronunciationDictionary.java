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

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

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

    /**
     * Trusted internal/registration path. Validation, stale invalidation and persistence are
     * recomputed from the latest content inside one ManagementState transaction.
     */
    public static PronunciationDictionarySnapshot upsert(PronunciationEntry replacement)
            throws IOException {
        if (replacement == null) throw new IllegalArgumentException("pronunciation entry is required");
        String semanticId = replacement.semanticId();
        Locale locale = replacement.locale();
        AuthorizationScope auditScope = scopeOrGlobal(semanticId);
        Map<String, String> auditDetails = new LinkedHashMap<>();
        auditDetails.put("locale", locale.toLanguageTag());
        auditDetails.put("revision", Integer.toString(replacement.revision()));
        auditDetails.put("reviewStatus", replacement.reviewStatus().name());
        try {
            ManagementState.transact(SYSTEM_ACTOR, auditScope,
                    "pronunciation.upsert", semanticId, auditDetails,
                    content -> {
                        PronunciationDictionarySnapshot latest = content.pronunciationDictionary();
                        PronunciationEntry previous = latest.find(semanticId, locale).orElse(null);
                        if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
                            if (previous != null && previous.equals(replacement)) throw new NoChange();
                            throw new IllegalArgumentException("unscoped legacy semantic id is OP recovery only");
                        }
                        SpeechScope scope = SpeechResourceAuthorization.requireKnownScope(content, semanticId);
                        SpeechResourceAuthorization.requireMutableLifecycle(content, scope);
                        validateRevision(previous, replacement);
                        if (previous != null && replacement.equals(previous)) throw new NoChange();
                        boolean contentChanged = previous != null
                                && (previous.revision() != replacement.revision()
                                || !contentEquivalent(previous, replacement));
                        PronunciationEntry stored;
                        if (contentChanged) {
                            stored = new PronunciationEntry(replacement.semanticId(),
                                    replacement.locale(), replacement.displayText(), replacement.reading(),
                                    replacement.strategy(), replacement.providerNotation(),
                                    replacement.providerOverrides(), replacement.revision(),
                                    ReviewStatus.UNREVIEWED, Optional.empty());
                        } else {
                            stored = new PronunciationEntry(replacement.semanticId(),
                                    replacement.locale(), replacement.displayText(), replacement.reading(),
                                    replacement.strategy(), replacement.providerNotation(),
                                    replacement.providerOverrides(), replacement.revision(),
                                    replacement.reviewStatus(), replacement.reviewProvenance());
                        }
                        auditDetails.put("contentChanged", Boolean.toString(contentChanged));
                        auditDetails.put("status", stored.reviewStatus().name());
                        PronunciationDictionarySnapshot proposed = dictionaryWith(latest, stored,
                                Instant.now(clock));
                        SpeechCatalogSnapshot catalog = applyStale(content.catalog(), stored,
                                proposed.updatedAt());
                        return new ManagementStateContent(content.organizations(), content.memberships(),
                                content.grants(), content.ownershipTransfers(), catalog, proposed);
                    });
        } catch (NoChange ignored) {
            return snapshot();
        }
        return snapshot();
    }

    /** Direct service overload using a fixed trusted context (tests/trusted callers). */
    public static PronunciationDictionarySnapshot edit(
            PronunciationEntry proposed, SpeechActorRef actor, boolean operator,
            Optional<SpeechScope> suppliedScope, Optional<Long> expectedEntryRevision,
            Optional<String> reason, Instant now) throws IOException {
        return edit(proposed, actor, SpeechMutationGuard.fixed(actor, operator, now), suppliedScope,
                expectedEntryRevision, false, Optional.empty(), reason);
    }

    /**
     * Content edit/create path. Content changes always produce UNREVIEWED with cleared provenance;
     * submission and review are separate actions for every actor, including OP. Same-revision
     * content edits (including display fields) are rejected.
     */
    public static PronunciationDictionarySnapshot edit(
            PronunciationEntry proposed, SpeechActorRef actor, SpeechMutationGuard guard,
            Optional<SpeechScope> suppliedScope, Optional<Long> expectedEntryRevision,
            boolean checkObserved, Optional<PronunciationEntry> expectedObserved,
            Optional<String> reason) throws IOException {
        if (proposed == null || actor == null || guard == null) {
            throw new IllegalArgumentException("pronunciation edit fields are required");
        }
        String semanticId = proposed.semanticId();
        Locale locale = proposed.locale();
        if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
            throw new IllegalArgumentException("unscoped legacy semantic id is OP recovery only");
        }
        SpeechScope scope = SpeechResourceAuthorization.requireScoped(semanticId).scope();
        Map<String, String> auditDetails = new LinkedHashMap<>();
        auditDetails.put("locale", locale.toLanguageTag());
        auditDetails.put("revision", Integer.toString(proposed.revision()));
        auditDetails.put("requestedStatus", proposed.reviewStatus().name());
        reason.filter(value -> !value.isBlank()).ifPresent(value -> auditDetails.put("reason", value.strip()));
        try {
            ManagementState.transact(actor, SpeechResourceAuthorization.speechScope(scope),
                    "pronunciation.edit", semanticId, auditDetails,
                    content -> {
                        SpeechMutationContext context = recheck(actor, guard);
                        SpeechScope latestScope = SpeechResourceAuthorization.requireKnownScope(content, semanticId);
                        SpeechResourceAuthorization.requireSuppliedScope(suppliedScope, latestScope);
                        SpeechResourceAuthorization.requireMutableLifecycle(content, latestScope);
                        SpeechResourceAuthorization.requirePermission(content, context.actor(), context.operator(),
                                latestScope, SpeechPermission.PRONUNCIATION_EDIT, context.now());
                        PronunciationDictionarySnapshot latest = content.pronunciationDictionary();
                        PronunciationEntry previous = latest.find(semanticId, locale).orElse(null);
                        compareObserved(checkObserved, expectedObserved, previous);
                        checkExpectedEntryRevision(previous, expectedEntryRevision);
                        if (proposed.reviewStatus() != ReviewStatus.UNREVIEWED) {
                            if (proposed.reviewStatus() == ReviewStatus.APPROVED
                                    || proposed.reviewStatus() == ReviewStatus.REJECTED) {
                                SpeechResourceAuthorization.requirePermission(content, context.actor(),
                                        context.operator(), latestScope, SpeechPermission.PRONUNCIATION_REVIEW,
                                        context.now());
                            }
                            throw new SpeechManagementConflict(
                                    "edit must leave entry UNREVIEWED; submit and review separately");
                        }
                        boolean contentChanged = previous == null
                                || previous.revision() != proposed.revision()
                                || !contentEquivalent(previous, proposed);
                        if (!contentChanged) {
                            if (proposed.reviewStatus() != previous.reviewStatus()) {
                                throw new SpeechManagementConflict("use separate submit and review actions");
                            }
                            throw new NoChange();
                        }
                        validateRevision(previous, proposed);
                        PronunciationEntry stored = new PronunciationEntry(proposed.semanticId(),
                                proposed.locale(), proposed.displayText(), proposed.reading(),
                                proposed.strategy(), proposed.providerNotation(),
                                proposed.providerOverrides(), proposed.revision(),
                                ReviewStatus.UNREVIEWED, Optional.empty());
                        auditDetails.put("contentChanged", "true");
                        auditDetails.put("status", ReviewStatus.UNREVIEWED.name());
                        if (previous != null) auditDetails.put("previousStatus", previous.reviewStatus().name());
                        PronunciationDictionarySnapshot proposedDictionary = dictionaryWith(latest, stored,
                                context.now());
                        SpeechCatalogSnapshot catalog = applyStaleForChangedContent(content.catalog(),
                                previous, stored, proposedDictionary.updatedAt());
                        recordStaleCount(auditDetails, content.catalog(), catalog, stored);
                        return new ManagementStateContent(content.organizations(), content.memberships(),
                                content.grants(), content.ownershipTransfers(), catalog, proposedDictionary);
                    });
        } catch (NoChange ignored) {
            return snapshot();
        }
        return snapshot();
    }

    /** Partial edit merged only after commit-time authorization on the latest snapshot. */
    public static PronunciationDictionarySnapshot patch(
            String semanticId, Locale locale,
            Optional<String> displayText, Optional<String> reading,
            Optional<PronunciationStrategy> strategy, Optional<String> providerNotation,
            Optional<Map<String, Object>> providerOverrides, Optional<Integer> requestedRevision,
            Optional<ReviewStatus> requestedStatus, SpeechActorRef actor, SpeechMutationGuard guard,
            Optional<SpeechScope> suppliedScope, Optional<Long> expectedEntryRevision,
            boolean checkObserved, Optional<PronunciationEntry> expectedObserved,
            Optional<String> reason) throws IOException {
        if (semanticId == null || locale == null || actor == null || guard == null) {
            throw new IllegalArgumentException("pronunciation edit fields are required");
        }
        if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
            throw new IllegalArgumentException("unscoped legacy semantic id is OP recovery only");
        }
        SpeechScope scope = SpeechResourceAuthorization.requireScoped(semanticId).scope();
        Map<String, String> auditDetails = new LinkedHashMap<>();
        auditDetails.put("locale", locale.toLanguageTag());
        reason.filter(value -> !value.isBlank()).ifPresent(value -> auditDetails.put("reason", value.strip()));
        try {
            ManagementState.transact(actor, SpeechResourceAuthorization.speechScope(scope),
                    "pronunciation.edit", semanticId, auditDetails,
                    content -> {
                        SpeechMutationContext context = recheck(actor, guard);
                        SpeechScope latestScope = SpeechResourceAuthorization.requireKnownScope(content, semanticId);
                        SpeechResourceAuthorization.requireSuppliedScope(suppliedScope, latestScope);
                        SpeechResourceAuthorization.requireMutableLifecycle(content, latestScope);
                        SpeechResourceAuthorization.requirePermission(content, context.actor(), context.operator(),
                                latestScope, SpeechPermission.PRONUNCIATION_EDIT, context.now());
                        PronunciationDictionarySnapshot latest = content.pronunciationDictionary();
                        PronunciationEntry previous = latest.find(semanticId, locale).orElse(null);
                        compareObserved(checkObserved, expectedObserved, previous);
                        checkExpectedEntryRevision(previous, expectedEntryRevision);
                        if (requestedStatus.isPresent()
                                && requestedStatus.get() != ReviewStatus.UNREVIEWED) {
                            if (requestedStatus.get() == ReviewStatus.APPROVED
                                    || requestedStatus.get() == ReviewStatus.REJECTED) {
                                SpeechResourceAuthorization.requirePermission(content, context.actor(),
                                        context.operator(), latestScope, SpeechPermission.PRONUNCIATION_REVIEW,
                                        context.now());
                            }
                            throw new SpeechManagementConflict(
                                    "edit must leave entry UNREVIEWED; submit and review separately");
                        }
                        String newDisplayText = displayText.orElse(previous == null ? null : previous.displayText());
                        if (newDisplayText == null) throw new IllegalArgumentException("displayText is required");
                        String newReading = reading.orElse(previous == null ? "" : previous.reading());
                        PronunciationStrategy newStrategy = strategy.orElse(
                                previous == null ? null : previous.strategy());
                        if (newStrategy == null) throw new IllegalArgumentException("strategy is required");
                        String newNotation = providerNotation.orElse(
                                previous == null ? "" : previous.providerNotation());
                        Map<String, Object> newOverrides = providerOverrides.orElse(
                                previous == null ? Map.of() : previous.providerOverrides());
                        PronunciationEntry candidate = new PronunciationEntry(semanticId, locale,
                                newDisplayText, newReading, newStrategy, newNotation, newOverrides,
                                requestedRevision.orElse(previous == null ? 0 : previous.revision()),
                                ReviewStatus.UNREVIEWED);
                        boolean contentChanged = previous == null
                                || !contentEquivalent(previous, candidate)
                                || requestedRevision.map(value -> value != previous.revision()).orElse(false);
                        int finalRevision = requestedRevision.orElse(previous == null ? 1
                                : previous.revision() + (contentChanged ? 1 : 0));
                        PronunciationEntry proposed = new PronunciationEntry(semanticId, locale,
                                newDisplayText, newReading, newStrategy, newNotation, newOverrides,
                                finalRevision, ReviewStatus.UNREVIEWED);
                        if (!contentChanged && finalRevision == previous.revision()) throw new NoChange();
                        if (previous != null && requestedRevision.isPresent()
                                && requestedRevision.get() == previous.revision()
                                && !contentEquivalent(previous, candidate)) {
                            throw new IllegalArgumentException(
                                    "changed pronunciation content requires a new revision");
                        }
                        validateRevision(previous, proposed);
                        PronunciationEntry stored = new PronunciationEntry(proposed.semanticId(),
                                proposed.locale(), proposed.displayText(), proposed.reading(),
                                proposed.strategy(), proposed.providerNotation(),
                                proposed.providerOverrides(), proposed.revision(),
                                ReviewStatus.UNREVIEWED, Optional.empty());
                        auditDetails.put("revision", Integer.toString(stored.revision()));
                        auditDetails.put("contentChanged", "true");
                        auditDetails.put("status", ReviewStatus.UNREVIEWED.name());
                        if (previous != null) auditDetails.put("previousStatus", previous.reviewStatus().name());
                        PronunciationDictionarySnapshot proposedDictionary = dictionaryWith(latest, stored,
                                context.now());
                        SpeechCatalogSnapshot catalog = applyStaleForChangedContent(content.catalog(),
                                previous, stored, proposedDictionary.updatedAt());
                        recordStaleCount(auditDetails, content.catalog(), catalog, stored);
                        return new ManagementStateContent(content.organizations(), content.memberships(),
                                content.grants(), content.ownershipTransfers(), catalog, proposedDictionary);
                    });
        } catch (NoChange ignored) {
            return snapshot();
        }
        return snapshot();
    }

    /** Direct service overload using a fixed trusted context (tests/trusted callers). */
    public static PronunciationDictionarySnapshot submit(
            String semanticId, Locale locale, SpeechActorRef actor, boolean operator,
            Optional<SpeechScope> suppliedScope, Optional<Long> expectedEntryRevision,
            Optional<String> reason, Instant now) throws IOException {
        return submit(semanticId, locale, actor, SpeechMutationGuard.fixed(actor, operator, now),
                suppliedScope, expectedEntryRevision, false, Optional.empty(), reason);
    }

    /** Explicit submission transitions UNREVIEWED -> NEEDS_REVIEW. */
    public static PronunciationDictionarySnapshot submit(
            String semanticId, Locale locale, SpeechActorRef actor, SpeechMutationGuard guard,
            Optional<SpeechScope> suppliedScope, Optional<Long> expectedEntryRevision,
            boolean checkObserved, Optional<PronunciationEntry> expectedObserved,
            Optional<String> reason) throws IOException {
        if (semanticId == null || locale == null || actor == null || guard == null) {
            throw new IllegalArgumentException("submission fields are required");
        }
        if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
            throw new IllegalArgumentException("unscoped legacy semantic id is OP recovery only");
        }
        SpeechScope scope = SpeechResourceAuthorization.requireScoped(semanticId).scope();
        Map<String, String> details = new LinkedHashMap<>();
        details.put("locale", locale.toLanguageTag());
        details.put("status", ReviewStatus.NEEDS_REVIEW.name());
        reason.filter(value -> !value.isBlank()).ifPresent(value -> details.put("reason", value.strip()));
        try {
            ManagementState.transact(actor, SpeechResourceAuthorization.speechScope(scope),
                    "pronunciation.submit", semanticId, details,
                    content -> {
                        SpeechMutationContext context = recheck(actor, guard);
                        SpeechScope latestScope = SpeechResourceAuthorization.requireKnownScope(content, semanticId);
                        SpeechResourceAuthorization.requireSuppliedScope(suppliedScope, latestScope);
                        SpeechResourceAuthorization.requireMutableLifecycle(content, latestScope);
                        SpeechResourceAuthorization.requirePermission(content, context.actor(), context.operator(),
                                latestScope, SpeechPermission.PRONUNCIATION_EDIT, context.now());
                        PronunciationDictionarySnapshot latest = content.pronunciationDictionary();
                        PronunciationEntry previous = latest.find(semanticId, locale).orElse(null);
                        compareObserved(checkObserved, expectedObserved, previous);
                        if (previous == null) throw new SpeechManagementConflict("pronunciation entry not found");
                        checkExpectedEntryRevision(previous, expectedEntryRevision);
                        if (previous.reviewStatus() != ReviewStatus.UNREVIEWED) {
                            throw new SpeechManagementConflict("only UNREVIEWED entries can be submitted for review");
                        }
                        PronunciationEntry stored = copyWithReview(previous, ReviewStatus.NEEDS_REVIEW,
                                Optional.empty());
                        PronunciationDictionarySnapshot proposed = dictionaryWith(latest, stored, context.now());
                        return content.withPronunciationDictionary(proposed);
                    });
        } catch (SpeechResourceNotFoundException gone) {
            throw new SpeechManagementConflict("pronunciation entry not found");
        }
        return snapshot();
    }

    /** Direct service overload using a fixed trusted context (tests/trusted callers). */
    public static PronunciationDictionarySnapshot review(
            String semanticId, Locale locale, ReviewStatus decision, SpeechActorRef actor,
            boolean operator, Optional<SpeechScope> suppliedScope,
            Optional<Long> expectedEntryRevision, Optional<String> reason, Instant now)
            throws IOException {
        return review(semanticId, locale, decision, actor, SpeechMutationGuard.fixed(actor, operator, now),
                suppliedScope, expectedEntryRevision, false, Optional.empty(), reason);
    }

    /** Explicit reviewer transition NEEDS_REVIEW -> APPROVED or REJECTED. */
    public static PronunciationDictionarySnapshot review(
            String semanticId, Locale locale, ReviewStatus decision, SpeechActorRef actor,
            SpeechMutationGuard guard, Optional<SpeechScope> suppliedScope,
            Optional<Long> expectedEntryRevision, boolean checkObserved,
            Optional<PronunciationEntry> expectedObserved, Optional<String> reason)
            throws IOException {
        if (semanticId == null || locale == null || decision == null || actor == null || guard == null) {
            throw new IllegalArgumentException("review fields are required");
        }
        if (decision != ReviewStatus.APPROVED && decision != ReviewStatus.REJECTED) {
            throw new IllegalArgumentException("review decision must be APPROVED or REJECTED");
        }
        if (SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
            throw new IllegalArgumentException("unscoped legacy semantic id is OP recovery only");
        }
        SpeechScope scope = SpeechResourceAuthorization.requireScoped(semanticId).scope();
        Map<String, String> details = new LinkedHashMap<>();
        details.put("locale", locale.toLanguageTag());
        details.put("status", decision.name());
        reason.filter(value -> !value.isBlank()).ifPresent(value -> details.put("reason", value.strip()));
        try {
            ManagementState.transact(actor, SpeechResourceAuthorization.speechScope(scope),
                    decision == ReviewStatus.APPROVED
                            ? "pronunciation.review.approved" : "pronunciation.review.rejected",
                    semanticId, details,
                    content -> {
                        SpeechMutationContext context = recheck(actor, guard);
                        SpeechScope latestScope = SpeechResourceAuthorization.requireKnownScope(content, semanticId);
                        SpeechResourceAuthorization.requireSuppliedScope(suppliedScope, latestScope);
                        SpeechResourceAuthorization.requireMutableLifecycle(content, latestScope);
                        SpeechResourceAuthorization.requirePermission(content, context.actor(), context.operator(),
                                latestScope, SpeechPermission.PRONUNCIATION_REVIEW, context.now());
                        PronunciationDictionarySnapshot latest = content.pronunciationDictionary();
                        PronunciationEntry previous = latest.find(semanticId, locale).orElse(null);
                        compareObserved(checkObserved, expectedObserved, previous);
                        if (previous == null) throw new SpeechManagementConflict("pronunciation entry not found");
                        if (expectedEntryRevision.isEmpty()) {
                            throw new SpeechManagementConflict("review requires the viewed pronunciation revision");
                        }
                        checkExpectedEntryRevision(previous, expectedEntryRevision);
                        if (previous.reviewStatus() != ReviewStatus.NEEDS_REVIEW) {
                            throw new SpeechManagementConflict("only NEEDS_REVIEW entries can be reviewed");
                        }
                        PronunciationEntry stored = copyWithReview(previous, decision,
                                Optional.of(new SpeechReviewProvenance(context.actor(),
                                        SpeechResourceAuthorization.speechScope(latestScope),
                                        context.now(), reason)));
                        PronunciationDictionarySnapshot proposed = dictionaryWith(latest, stored, context.now());
                        return content.withPronunciationDictionary(proposed);
                    });
        } catch (SpeechResourceNotFoundException gone) {
            throw new SpeechManagementConflict("pronunciation entry not found");
        }
        return snapshot();
    }

    /** Direct service overload using a fixed trusted context (tests/trusted callers). */
    public static PronunciationDictionarySnapshot recoverLegacy(
            PronunciationEntry replacement, SpeechActorRef actor, boolean operator,
            Optional<Long> expectedEntryRevision, Optional<String> reason, Instant now)
            throws IOException {
        return recoverLegacy(replacement, actor, SpeechMutationGuard.fixed(actor, operator, now),
                expectedEntryRevision, false, Optional.empty(), reason);
    }

    /** Separate OP recovery path for an existing unscoped legacy entry; identity is unchanged. */
    public static PronunciationDictionarySnapshot recoverLegacy(
            PronunciationEntry replacement, SpeechActorRef actor, SpeechMutationGuard guard,
            Optional<Long> expectedEntryRevision, boolean checkObserved,
            Optional<PronunciationEntry> expectedObserved, Optional<String> reason) throws IOException {
        if (replacement == null || actor == null || guard == null) {
            throw new IllegalArgumentException("legacy recovery fields are required");
        }
        String semanticId = replacement.semanticId();
        if (!SpeechResourceAuthorization.isLegacyUnscoped(semanticId)) {
            throw new IllegalArgumentException("entry is not unscoped legacy data");
        }
        Locale locale = replacement.locale();
        Map<String, String> details = new LinkedHashMap<>();
        details.put("locale", locale.toLanguageTag());
        details.put("revision", Integer.toString(replacement.revision()));
        details.put("status", replacement.reviewStatus().name());
        details.put("legacyUnscoped", "true");
        details.put("operatorOverride", "true");
        reason.filter(value -> !value.isBlank()).ifPresent(value -> details.put("reason", value.strip()));
        try {
            ManagementState.transact(actor, GlobalAuthorizationScope.INSTANCE,
                    "pronunciation.legacy.recovery", semanticId, details,
                    content -> {
                        SpeechMutationContext context = recheck(actor, guard);
                        if (!context.operator()) {
                            throw new SecurityException("OPERATOR_REQUIRED: legacy recovery requires current OP");
                        }
                        PronunciationDictionarySnapshot latest = content.pronunciationDictionary();
                        PronunciationEntry previous = latest.find(semanticId, locale).orElse(null);
                        compareObserved(checkObserved, expectedObserved, previous);
                        if (previous == null) throw new SpeechManagementConflict("pronunciation entry not found");
                        checkExpectedEntryRevision(previous, expectedEntryRevision);
                        validateRevision(previous, replacement);
                        if (previous.equals(replacement)) throw new NoChange();
                        Optional<SpeechReviewProvenance> provenance = replacement.reviewStatus()
                                == ReviewStatus.APPROVED || replacement.reviewStatus() == ReviewStatus.REJECTED
                                ? Optional.of(new SpeechReviewProvenance(context.actor(),
                                        GlobalAuthorizationScope.INSTANCE, context.now(), reason))
                                : Optional.empty();
                        PronunciationEntry stored = new PronunciationEntry(replacement.semanticId(),
                                replacement.locale(), replacement.displayText(), replacement.reading(),
                                replacement.strategy(), replacement.providerNotation(),
                                replacement.providerOverrides(), replacement.revision(),
                                replacement.reviewStatus(), provenance);
                        PronunciationDictionarySnapshot proposed = dictionaryWith(latest, stored, context.now());
                        return content.withPronunciationDictionary(proposed);
                    });
        } catch (SpeechResourceNotFoundException gone) {
            throw new SpeechManagementConflict("pronunciation entry not found");
        } catch (NoChange ignored) {
            return snapshot();
        }
        return snapshot();
    }

    static synchronized void resetForTests(Clock testClock) {
        clock = testClock;
        ManagementState.resetForTests(testClock);
    }

    private static SpeechMutationContext recheck(SpeechActorRef actor, SpeechMutationGuard guard) {
        SpeechMutationContext context = guard.recheck();
        if (context == null) throw new SecurityException("AUTHORIZATION_CONTEXT_REQUIRED");
        if (!context.actor().equals(actor)) throw new SecurityException("ACTOR_CHANGED");
        return context;
    }

    private static void compareObserved(boolean checkObserved, Optional<PronunciationEntry> expectedObserved,
                                        PronunciationEntry actual) {
        if (!checkObserved) return;
        if (!Objects.equals(expectedObserved, Optional.ofNullable(actual))) {
            throw new SpeechManagementConflict("pronunciation entry changed");
        }
    }

    private static PronunciationDictionarySnapshot dictionaryWith(PronunciationDictionarySnapshot current,
                                                                   PronunciationEntry replacement,
                                                                   Instant updatedAt) {
        Map<String, PronunciationEntry> entries = new LinkedHashMap<>();
        current.entries().forEach(entry -> entries.put(
                PronunciationDictionarySnapshot.identity(entry.semanticId(), entry.locale()), entry));
        entries.put(PronunciationDictionarySnapshot.identity(replacement.semanticId(), replacement.locale()),
                replacement);
        return new PronunciationDictionarySnapshot(
                PronunciationDictionarySnapshot.CURRENT_SCHEMA_VERSION,
                current.revision() + 1,
                updatedAt,
                new ArrayList<>(entries.values()));
    }

    private static SpeechCatalogSnapshot applyStale(SpeechCatalogSnapshot catalog,
                                                     PronunciationEntry replacement,
                                                     Instant updatedAt) {
        List<SpeechCatalogEntry> staleEntries = SpeechCatalog.staleEntries(catalog,
                replacement.semanticId(), replacement.locale(), replacement.revision());
        if (staleEntries.equals(catalog.entries())) return catalog;
        return new SpeechCatalogSnapshot(SpeechCatalogSnapshot.CURRENT_SCHEMA_VERSION,
                SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION, catalog.revision() + 1,
                updatedAt, staleEntries);
    }

    private static SpeechCatalogSnapshot applyStaleForChangedContent(SpeechCatalogSnapshot catalog,
                                                                    PronunciationEntry previous,
                                                                    PronunciationEntry stored,
                                                                    Instant updatedAt) {
        if (previous == null) return applyStale(catalog, stored, updatedAt);
        if (previous.revision() == stored.revision()
                && contentEquivalent(previous, stored)) {
            return catalog;
        }
        return applyStale(catalog, stored, updatedAt);
    }

    private static void recordStaleCount(Map<String, String> details, SpeechCatalogSnapshot before,
                                         SpeechCatalogSnapshot after, PronunciationEntry stored) {
        if (after.equals(before)) return;
        int invalidated = 0;
        for (SpeechCatalogEntry entry : after.entries()) {
            if (entry.key().semanticId().equals(stored.semanticId())
                    && entry.key().locale().equals(stored.locale())
                    && entry.status() == SpeechAssetStatus.STALE
                    && before.find(entry.key())
                            .map(old -> old.status() != SpeechAssetStatus.STALE)
                            .orElse(false)) {
                invalidated++;
            }
        }
        details.put("staleCatalogEntries", Integer.toString(invalidated));
    }

    private static PronunciationEntry copyWithReview(PronunciationEntry previous, ReviewStatus status,
                                                       Optional<SpeechReviewProvenance> provenance) {
        return new PronunciationEntry(previous.semanticId(), previous.locale(), previous.displayText(),
                previous.reading(), previous.strategy(), previous.providerNotation(),
                previous.providerOverrides(), previous.revision(), status, provenance);
    }

    private static void validateRevision(PronunciationEntry previous, PronunciationEntry replacement) {
        if (previous == null) return;
        if (replacement.revision() < previous.revision()) {
            throw new IllegalArgumentException("pronunciation revision cannot move backwards");
        }
        if (replacement.revision() == previous.revision() && !contentEquivalent(previous, replacement)) {
            throw new IllegalArgumentException(
                    "changed pronunciation content requires a new revision, including display fields");
        }
    }

    private static void checkExpectedEntryRevision(PronunciationEntry previous,
                                                    Optional<Long> expectedEntryRevision) {
        if (expectedEntryRevision.isPresent()
                && (previous == null || previous.revision() != expectedEntryRevision.get())) {
            throw new SpeechManagementConflict("pronunciation revision changed");
        }
    }

    private static boolean contentEquivalent(PronunciationEntry left, PronunciationEntry right) {
        return left.semanticId().equals(right.semanticId())
                && left.locale().equals(right.locale())
                && left.displayText().equals(right.displayText())
                && synthesisEquivalent(left, right);
    }

    private static boolean synthesisEquivalent(PronunciationEntry left, PronunciationEntry right) {
        return left.reading().equals(right.reading())
                && left.strategy() == right.strategy()
                && left.providerNotation().equals(right.providerNotation())
                && left.providerOverrides().equals(right.providerOverrides());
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

    private static final class NoChange extends RuntimeException {}
}
