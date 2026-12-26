package io.github.liquidcatmofu.abs.permissions;

import io.github.liquidcatmofu.abs.authorization.*;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.PronunciationEntry;
import io.github.liquidcatmofu.abs.speech.ReviewStatus;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKey;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKeyCanonicalizer;
import io.github.liquidcatmofu.abs.speech.SpeechAssetStatus;
import io.github.liquidcatmofu.abs.speech.SpeechCatalog;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogEntry;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechManagementConflict;
import io.github.liquidcatmofu.abs.speech.SpeechMutationContext;
import io.github.liquidcatmofu.abs.speech.SpeechMutationGuard;
import io.github.liquidcatmofu.abs.speech.SpeechResourceNotFoundException;
import io.github.liquidcatmofu.abs.speech.SpeechReviewProvenance;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Detailed review and approval workflow owned by the optional Permissions addon. */
final class PermissionsReviewOperations implements ReviewOperations {
    private final AuthorizationProviderEnvironment environment;

    PermissionsReviewOperations(AuthorizationProviderEnvironment environment) {
        this.environment = environment;
    }

    @Override
    public SpeechCatalogSnapshot reviewCatalog(
            String persistenceId, String expectedGeneration, SpeechAssetStatus decision,
            SpeechActorRef actor, SpeechMutationGuard guard, Optional<SpeechScope> suppliedScope,
            Optional<Long> expectedCatalogRevision, boolean checkObserved,
            Optional<SpeechCatalogEntry> expectedObserved, Optional<String> reason) throws IOException {
        if (persistenceId == null || !persistenceId.matches("[0-9a-f]{64}")
                || decision == null || actor == null || guard == null) {
            throw new IllegalArgumentException("review fields are required");
        }
        if (decision != SpeechAssetStatus.APPROVED && decision != SpeechAssetStatus.REJECTED) {
            throw new IllegalArgumentException("review decision must be APPROVED or REJECTED");
        }
        SpeechCatalogEntry admission = checkObserved
                ? expectedObserved.orElseThrow(SpeechResourceNotFoundException::new)
                : environment.snapshot().content().catalog().findByPersistenceId(persistenceId)
                        .orElseThrow(SpeechResourceNotFoundException::new);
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
            environment.transact(actor, SpeechResourceAuthorization.speechScope(scope),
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
                                SpeechCatalog.reviewGeneration(current, environment.snapshot().auditEvents()))) {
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
        return environment.snapshot().content().catalog();
    }

    @Override
    public SpeechCatalogSnapshot recoverLegacyCatalogStatus(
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
            environment.transact(actor, GlobalAuthorizationScope.INSTANCE,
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
        return environment.snapshot().content().catalog();
    }

    @Override
    public PronunciationDictionarySnapshot submitPronunciation(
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
            environment.transact(actor, SpeechResourceAuthorization.speechScope(scope),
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
        return environment.snapshot().content().pronunciationDictionary();
    }

    @Override
    public PronunciationDictionarySnapshot reviewPronunciation(
            String semanticId, Locale locale, ReviewStatus decision, SpeechActorRef actor,
            SpeechMutationGuard guard, Optional<SpeechScope> suppliedScope,
            Optional<Long> expectedEntryRevision, boolean checkObserved,
            Optional<PronunciationEntry> expectedObserved, Optional<String> reason) throws IOException {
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
            environment.transact(actor, SpeechResourceAuthorization.speechScope(scope),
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
        return environment.snapshot().content().pronunciationDictionary();
    }

    @Override
    public PronunciationDictionarySnapshot recoverLegacyPronunciation(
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
            environment.transact(actor, GlobalAuthorizationScope.INSTANCE,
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
            return environment.snapshot().content().pronunciationDictionary();
        }
        return environment.snapshot().content().pronunciationDictionary();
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

    private static void checkExpectedEntryRevision(PronunciationEntry previous,
                                                    Optional<Long> expectedEntryRevision) {
        if (expectedEntryRevision.isPresent()
                && (previous == null || previous.revision() != expectedEntryRevision.get())) {
            throw new SpeechManagementConflict("pronunciation revision changed");
        }
    }

    private static void validateRevision(PronunciationEntry previous, PronunciationEntry replacement) {
        if (previous == null) return;
        if (replacement.revision() < previous.revision()) {
            throw new IllegalArgumentException("pronunciation revision cannot move backwards");
        }
        if (replacement.revision() == previous.revision()
                && !contentEquivalent(previous, replacement)) {
            throw new IllegalArgumentException(
                    "changed pronunciation content requires a new revision, including display fields");
        }
    }

    private static boolean contentEquivalent(PronunciationEntry left, PronunciationEntry right) {
        return left.semanticId().equals(right.semanticId())
                && left.locale().equals(right.locale())
                && left.displayText().equals(right.displayText())
                && left.reading().equals(right.reading())
                && left.strategy() == right.strategy()
                && left.providerNotation().equals(right.providerNotation())
                && left.providerOverrides().equals(right.providerOverrides());
    }

    private static PronunciationEntry copyWithReview(PronunciationEntry previous, ReviewStatus status,
                                                       Optional<SpeechReviewProvenance> provenance) {
        return new PronunciationEntry(previous.semanticId(), previous.locale(), previous.displayText(),
                previous.reading(), previous.strategy(), previous.providerNotation(),
                previous.providerOverrides(), previous.revision(), status, provenance);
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

    private static SpeechCatalogEntry copyEntry(SpeechCatalogEntry entry, SpeechAssetKey key,
                                                SpeechAssetStatus status,
                                                Optional<SpeechReviewProvenance> provenance) {
        return new SpeechCatalogEntry(key, entry.absAudioAssetId(), entry.contentHash(),
                entry.granularity(), status, entry.origin(), entry.manualProductionStatus(),
                entry.createdAt(), entry.metadata(), provenance);
    }

    private static void requireCurrentPronunciation(ManagementStateContent content, SpeechAssetKey key) {
        var pronunciation = content.pronunciationDictionary().find(key.semanticId(), key.locale());
        if (pronunciation.isPresent() && key.pronunciationRevision() < pronunciation.get().revision()) {
            throw new SpeechManagementConflict("pronunciation revision advanced");
        }
    }

    private static final class NoChange extends RuntimeException {}
}
