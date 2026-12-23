package io.github.liquidcatmofu.abs.speech;

import io.github.liquidcatmofu.abs.authorization.AuthorizationGrant;
import io.github.liquidcatmofu.abs.authorization.AuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.ManagementStateContent;
import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationMembership;
import io.github.liquidcatmofu.abs.authorization.OrganizationRole;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.authorization.ScopedSemanticId;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.SpeechScope;
import io.github.liquidcatmofu.abs.permissions.PermissionsTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class SpeechManagementWorkflowTest {
    private static final Instant NOW = Instant.parse("2026-08-10T12:00:00Z");
    private static final OrganizationId ORG_A = new OrganizationId("company_a");
    private static final OrganizationId ORG_B = new OrganizationId("company_b");
    private static final UUID EDITOR_A = UUID.fromString("00000000-0000-0000-0000-000000000101");
    private static final UUID REVIEWER_A = UUID.fromString("00000000-0000-0000-0000-000000000102");
    private static final UUID EDITOR_B = UUID.fromString("00000000-0000-0000-0000-000000000103");
    private static final UUID MANAGER_A = UUID.fromString("00000000-0000-0000-0000-000000000104");
    private static final UUID OP = UUID.fromString("00000000-0000-0000-0000-000000000105");
    private static final SpeechActorRef SYSTEM = new SpeechActorRef(SpeechActorType.SYSTEM, "abs", "test");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);

    @TempDir
    Path world;

    @BeforeEach
    void setUp() throws Exception {
        SpeechCatalog.resetForTests(CLOCK);
        SpeechCatalog.init(world);
        PronunciationDictionary.init(world);
        seed(content -> new ManagementStateContent(
                List.of(new Organization(ORG_A, "Company A", OrganizationStatus.ACTIVE),
                        new Organization(ORG_B, "Company B", OrganizationStatus.ACTIVE)),
                List.of(new OrganizationMembership(ORG_A, EDITOR_A, Set.of(OrganizationRole.EDITOR)),
                        new OrganizationMembership(ORG_A, REVIEWER_A, Set.of(OrganizationRole.REVIEWER)),
                        new OrganizationMembership(ORG_B, EDITOR_B, Set.of(OrganizationRole.EDITOR)),
                        new OrganizationMembership(ORG_A, MANAGER_A, Set.of(OrganizationRole.MANAGER))),
                content.grants(), content.ownershipTransfers(), content.catalog(),
                content.pronunciationDictionary()));
        PermissionsTestSupport.installDetailed();
    }

    @AfterEach
    void tearDown() {
        PermissionsTestSupport.clearRegistry();
        ManagementState.resetForTests(Clock.systemUTC());
    }

    @Test
    void derivesScopeOnlyFromScopedSemanticIdAndValidatesKnownOrganizationAndSuppliedScope() throws Exception {
        assertEquals(new ScopedSemanticId(SpeechScope.publicScope(), "station.tokyo"),
                ScopedSemanticId.parse("public:station.tokyo"));
        assertEquals("org.company_a:station.tokyo",
                ScopedSemanticId.parse("org.company_a:station.tokyo").value());

        PronunciationEntry base = pronunciation("org.company_a:station.tokyo", "日本橋", "にほんばし", 1,
                ReviewStatus.UNREVIEWED);
        assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.edit(base,
                SpeechActorRef.player(EDITOR_A), false,
                Optional.of(SpeechScope.organization(ORG_B)), Optional.empty(), Optional.empty(), NOW));
        PronunciationDictionary.edit(base, SpeechActorRef.player(EDITOR_A), false,
                Optional.of(SpeechScope.organization(ORG_A)), Optional.empty(), Optional.empty(), NOW);
        assertNotNull(PronunciationDictionary.snapshot()
                .find("org.company_a:station.tokyo", Locale.JAPAN).orElseThrow());

        assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.edit(
                pronunciation("org.unknown_org:station.tokyo", "未知", "みち", 1, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW));
        assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.edit(
                pronunciation("station.tokyo", "旧", "きゅう", 1, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(OP), true, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
        assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.edit(
                pronunciation("public:", "不正", "ふせい", 1, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(OP), true, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
        assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.edit(
                pronunciation("org.company_a", "不正", "ふせい", 1, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.empty(), Optional.empty(), NOW));

        PronunciationEntry badReading = pronunciation("org.company_a:station.tokyo", "日本橋", "にっぽんばし",
                1, ReviewStatus.UNREVIEWED);
        assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.edit(badReading,
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.empty(), Optional.empty(), NOW));

        // Same local id across organizations and Public remain distinct stored identities.
        PronunciationDictionary.edit(pronunciation("org.company_b:station.tokyo", "日本橋", "にほんばしB",
                1, ReviewStatus.UNREVIEWED), SpeechActorRef.player(EDITOR_B), false,
                Optional.empty(), Optional.empty(), Optional.empty(), NOW);
        PronunciationDictionary.edit(pronunciation("public:station.tokyo", "日本橋", "にほんばしP",
                1, ReviewStatus.UNREVIEWED), SpeechActorRef.player(OP), true,
                Optional.empty(), Optional.empty(), Optional.empty(), NOW);
        assertEquals("にほんばし", PronunciationDictionary.snapshot()
                .find("org.company_a:station.tokyo", Locale.JAPAN).orElseThrow().reading());
        assertEquals("にほんばしB", PronunciationDictionary.snapshot()
                .find("org.company_b:station.tokyo", Locale.JAPAN).orElseThrow().reading());
        assertEquals("にほんばしP", PronunciationDictionary.snapshot()
                .find("public:station.tokyo", Locale.JAPAN).orElseThrow().reading());

        SpeechAssetKey a = key("org.company_a:station.tokyo", 1, 1);
        SpeechAssetKey b = key("org.company_b:station.tokyo", 1, 1);
        SpeechAssetKey p = key("public:station.tokyo", 1, 1);
        assertNotEquals(SpeechAssetKeyCanonicalizer.persistenceId(a),
                SpeechAssetKeyCanonicalizer.persistenceId(b));
        assertNotEquals(SpeechAssetKeyCanonicalizer.persistenceId(a),
                SpeechAssetKeyCanonicalizer.persistenceId(p));
        assertEquals(1, SpeechAssetKeyCanonicalizer.KEY_FORMAT_VERSION);
    }

    @Test
    void noncanonicalAndMalformedStoredIdsStayIsolatedAndUnchanged() throws Exception {
        var ids = List.of("public: station.tokyo", "org.company_a: station.tokyo", "public:", "station.tokyo");
        var catalog = ids.stream().map(id -> catalogEntry(id, 1, SpeechAssetStatus.APPROVED,
                "original", Optional.empty())).toList();
        var pronunciations = ids.stream().map(id -> pronunciation(id, "東京", "とうきょう", 1,
                ReviewStatus.APPROVED)).toList();
        seed(content -> content.withCatalog(new SpeechCatalogSnapshot(1, 1, 1, NOW, catalog))
                .withPronunciationDictionary(new PronunciationDictionarySnapshot(1, 1, NOW, pronunciations)));
        var before = ManagementState.snapshot();
        for (String id : ids) {
            assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.edit(
                    pronunciation(id, "変更", "へんこう", 2, ReviewStatus.UNREVIEWED),
                    SpeechActorRef.player(OP), true, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
            assertThrows(IllegalArgumentException.class, () -> SpeechCatalog.register(
                    catalogEntry(id, 1, SpeechAssetStatus.NEEDS_REVIEW, "new", Optional.empty()),
                    SpeechActorRef.player(OP), true, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
            assertEquals(before, ManagementState.snapshot());
        }
        for (String id : List.of("org.company_a:station.tokyo", "public:station.tokyo")) {
            PronunciationDictionary.edit(pronunciation(id, "東京", "とうきょう", 2, ReviewStatus.UNREVIEWED),
                    SpeechActorRef.player(OP), true, Optional.empty(), Optional.empty(), Optional.empty(), NOW);
        }
        SpeechCatalog.resetForTests(CLOCK);
        SpeechCatalog.init(world);
        for (var entry : catalog) {
            assertEquals(entry, SpeechCatalog.snapshot().findByPersistenceId(entry.persistenceId()).orElseThrow());
        }
        for (var entry : pronunciations) {
            assertEquals(entry, PronunciationDictionary.snapshot().find(entry.semanticId(), entry.locale()).orElseThrow());
        }
    }

    @Test
    void legacyUnscopedDataIsPreservedAndOnlyRecoveredByOpWithoutRehashOrPublicMigration() throws Exception {
        String legacySemantic = "station.tokyo";
        PronunciationEntry legacyPronunciation = pronunciation(legacySemantic, "旧表示", "きゅう", 1,
                ReviewStatus.APPROVED);
        SpeechCatalogEntry legacyCatalog = catalogEntry(legacySemantic, 1, SpeechAssetStatus.APPROVED,
                "legacy-provider", Optional.empty());
        String originalPersistenceId = legacyCatalog.persistenceId();
        seed(content -> new ManagementStateContent(content.organizations(), content.memberships(),
                content.grants(), content.ownershipTransfers(),
                new SpeechCatalogSnapshot(1, 1, 1, NOW, List.of(legacyCatalog)),
                new PronunciationDictionarySnapshot(1, 1, NOW, List.of(legacyPronunciation))));

        SpeechCatalog.commit(List.of(catalogEntry("org.company_a:station.new", 1,
                SpeechAssetStatus.NEEDS_REVIEW, "new-provider", Optional.empty())));
        assertEquals(Optional.of(legacyCatalog),
                SpeechCatalog.snapshot().find(legacyCatalog.key()));
        assertThrows(IllegalArgumentException.class, () -> SpeechCatalog.commit(List.of(
                catalogEntry(legacySemantic, 1, SpeechAssetStatus.NEEDS_REVIEW, "changed", Optional.empty()))));
        assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.upsert(
                pronunciation(legacySemantic, "旧表示", "へんこう", 2, ReviewStatus.UNREVIEWED)));
        assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.edit(
                pronunciation(legacySemantic, "旧表示", "きゅう", 1, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(OP), true, Optional.empty(), Optional.empty(), Optional.empty(), NOW));

        SpeechCatalog.recoverLegacyStatus(originalPersistenceId, SpeechAssetStatus.NEEDS_REVIEW,
                SpeechActorRef.player(OP), true, Optional.empty(), Optional.of("調査"), NOW);
        ManagementStateSnapshotView audit = new ManagementStateSnapshotView(ManagementState.snapshot());
        assertEquals("catalog.legacy.recovery", audit.lastAction());
        assertEquals(GlobalAuthorizationScope.INSTANCE, audit.lastScope());
        assertEquals("true", ManagementState.snapshot().auditEvents().get(
                ManagementState.snapshot().auditEvents().size() - 1).details().get("operatorOverride"));
        SpeechCatalogEntry recovered = SpeechCatalog.snapshot().findByPersistenceId(originalPersistenceId)
                .orElseThrow();
        assertEquals(originalPersistenceId, recovered.persistenceId());
        assertEquals(legacySemantic, recovered.key().semanticId());
        assertEquals(HASH_A, recovered.contentHash());
        assertFalse(recovered.key().semanticId().startsWith("public:"));

        PronunciationDictionary.recoverLegacy(
                pronunciation(legacySemantic, "旧表示", "きゅう", 1, ReviewStatus.REJECTED),
                SpeechActorRef.player(OP), true, Optional.of(1L), Optional.of("旧式"), NOW);
        assertEquals("station.tokyo", PronunciationDictionary.snapshot()
                .find(legacySemantic, Locale.JAPAN).orElseThrow().semanticId());
        assertThrows(SecurityException.class, () -> PronunciationDictionary.recoverLegacy(
                pronunciation(legacySemantic, "旧表示", "きゅう", 1, ReviewStatus.APPROVED),
                SpeechActorRef.player(REVIEWER_A), false, Optional.of(1L), Optional.empty(), NOW));
        assertEquals("pronunciation.legacy.recovery", ManagementState.snapshot().auditEvents().get(
                ManagementState.snapshot().auditEvents().size() - 1).action());

        SpeechCatalog.resetForTests(CLOCK);
        SpeechCatalog.init(world);
        assertEquals(2, ManagementState.snapshot().schemaVersion());
        assertEquals(Optional.of(originalPersistenceId),
                SpeechCatalog.snapshot().entries().stream()
                        .filter(entry -> entry.persistenceId().equals(originalPersistenceId))
                        .map(SpeechCatalogEntry::persistenceId).findFirst());
        assertEquals(ReviewStatus.REJECTED, PronunciationDictionary.snapshot()
                .find(legacySemantic, Locale.JAPAN).orElseThrow().reviewStatus());
    }

    @Test
    void editorAndReviewerWorkflowIsSeparatedAndEditsResetApproval() throws Exception {
        String semanticId = "org.company_a:workflow";
        PronunciationEntry draft = pronunciation(semanticId, "日本橋", "にほんばし", 1, ReviewStatus.UNREVIEWED);
        PronunciationDictionary.edit(draft, SpeechActorRef.player(EDITOR_A), false,
                Optional.empty(), Optional.empty(), Optional.empty(), NOW);
        PronunciationEntry created = PronunciationDictionary.snapshot()
                .find(semanticId, Locale.JAPAN).orElseThrow();
        assertEquals(ReviewStatus.UNREVIEWED, created.reviewStatus());
        assertTrue(created.reviewProvenance().isEmpty());
        assertEquals("pronunciation.edit", ManagementState.snapshot().auditEvents().get(
                ManagementState.snapshot().auditEvents().size() - 1).action());

        // Editor cannot approve via upsert/edit.
        long revisionBefore = ManagementState.snapshot().revision();
        int auditBefore = ManagementState.snapshot().auditEvents().size();
        assertThrows(SecurityException.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "日本橋", "にほんばし", 1, ReviewStatus.APPROVED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW));
        assertEquals(revisionBefore, ManagementState.snapshot().revision());
        assertEquals(auditBefore, ManagementState.snapshot().auditEvents().size());

        // Approve before submission is not a documented transition.
        assertThrows(SpeechManagementConflict.class, () -> PronunciationDictionary.review(
                semanticId, Locale.JAPAN, ReviewStatus.APPROVED,
                SpeechActorRef.player(REVIEWER_A), false, Optional.empty(),
                Optional.empty(), Optional.empty(), NOW));

        PronunciationDictionary.submit(semanticId, Locale.JAPAN,
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.of(1L),
                Optional.empty(), NOW);
        assertEquals(ReviewStatus.NEEDS_REVIEW, PronunciationDictionary.snapshot()
                .find(semanticId, Locale.JAPAN).orElseThrow().reviewStatus());
        assertThrows(SecurityException.class, () -> PronunciationDictionary.review(
                semanticId, Locale.JAPAN, ReviewStatus.APPROVED,
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(),
                Optional.of(1L), Optional.empty(), NOW));
        assertThrows(SecurityException.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "日本橋", "にっぽんばし", 2, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(REVIEWER_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW));

        PronunciationDictionary.review(semanticId, Locale.JAPAN, ReviewStatus.APPROVED,
                SpeechActorRef.player(REVIEWER_A), false, Optional.empty(), Optional.of(1L),
                Optional.of("資料確認"), NOW);
        PronunciationEntry approved = PronunciationDictionary.snapshot()
                .find(semanticId, Locale.JAPAN).orElseThrow();
        assertEquals(ReviewStatus.APPROVED, approved.reviewStatus());
        assertEquals(SpeechActorRef.player(REVIEWER_A), approved.reviewProvenance().orElseThrow().reviewer());
        assertEquals(new SpeechAuthorizationScope(new SpeechScope(
                SpeechScope.Kind.ORGANIZATION, Optional.of(ORG_A))),
                approved.reviewProvenance().orElseThrow().scope());
        assertEquals(Optional.of("資料確認"), approved.reviewProvenance().orElseThrow().reason());
        var reviewedEvent = ManagementState.snapshot().auditEvents().get(
                ManagementState.snapshot().auditEvents().size() - 1);
        assertEquals("pronunciation.review.approved", reviewedEvent.action());
        assertEquals(SpeechActorRef.player(REVIEWER_A), reviewedEvent.actor());
        assertEquals(new SpeechAuthorizationScope(new SpeechScope(
                SpeechScope.Kind.ORGANIZATION, Optional.of(ORG_A))), reviewedEvent.scope());

        // Same-revision content edits are rejected even for display fields.
        assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "日本橋（新表記）", "にほんばし", 1, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW));
        PronunciationDictionary.edit(
                pronunciation(semanticId, "日本橋（新表記）", "にほんばし", 2, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.of(1L),
                Optional.empty(), NOW);
        PronunciationEntry editedText = PronunciationDictionary.snapshot()
                .find(semanticId, Locale.JAPAN).orElseThrow();
        assertEquals(ReviewStatus.UNREVIEWED, editedText.reviewStatus());
        assertEquals(2, editedText.revision());
        assertEquals("日本橋（新表記）", editedText.displayText());
        assertTrue(editedText.reviewProvenance().isEmpty());

        // Reading/provider edits require a new pronunciation revision and reset state again.
        assertThrows(IllegalArgumentException.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "日本橋（新表記）", "にっぽんばし", 2, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW));
        PronunciationDictionary.edit(
                pronunciation(semanticId, "日本橋（新表記）", "にっぽんばし", 3, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.of(2L),
                Optional.empty(), NOW);
        PronunciationEntry editedReading = PronunciationDictionary.snapshot()
                .find(semanticId, Locale.JAPAN).orElseThrow();
        assertEquals(3, editedReading.revision());
        assertEquals(ReviewStatus.UNREVIEWED, editedReading.reviewStatus());
        assertEquals("にっぽんばし", editedReading.reading());

        // Bundled approval/submission through edit is denied even for OP and combined roles.
        assertThrows(SpeechManagementConflict.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "日本橋（新表記）", "にっぽんばし", 4, ReviewStatus.APPROVED),
                SpeechActorRef.player(OP), true, Optional.empty(), Optional.empty(),
                Optional.of("bundled"), NOW));
        assertThrows(SpeechManagementConflict.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "日本橋（新表記）", "にっぽんばし", 4, ReviewStatus.NEEDS_REVIEW),
                SpeechActorRef.player(OP), true, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW));

        // Combined EDITOR+REVIEWER roles have no additional self-review ban, but still use separate actions.
        UUID combined = UUID.fromString("00000000-0000-0000-0000-000000000106");
        seed(content -> new ManagementStateContent(content.organizations(),
                append(content.memberships(), new OrganizationMembership(ORG_A, combined,
                        Set.of(OrganizationRole.EDITOR, OrganizationRole.REVIEWER))),
                content.grants(), content.ownershipTransfers(), content.catalog(),
                content.pronunciationDictionary()));
        assertThrows(SpeechManagementConflict.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "日本橋（新表記）", "にっぽんばし", 4, ReviewStatus.APPROVED),
                SpeechActorRef.player(combined), false, Optional.empty(), Optional.empty(),
                Optional.of("combined"), NOW));
        PronunciationDictionary.edit(
                pronunciation(semanticId, "日本橋（新表記）", "にっぽんばし", 4, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(combined), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW);
        PronunciationDictionary.submit(semanticId, Locale.JAPAN, SpeechActorRef.player(combined),
                false, Optional.empty(), Optional.of(4L), Optional.empty(), NOW);
        PronunciationDictionary.review(semanticId, Locale.JAPAN, ReviewStatus.APPROVED,
                SpeechActorRef.player(combined), false, Optional.empty(), Optional.of(4L),
                Optional.of("combined"), NOW);
        PronunciationEntry combinedApproved = PronunciationDictionary.snapshot()
                .find(semanticId, Locale.JAPAN).orElseThrow();
        assertEquals(ReviewStatus.APPROVED, combinedApproved.reviewStatus());
        assertEquals(SpeechActorRef.player(combined),
                combinedApproved.reviewProvenance().orElseThrow().reviewer());

        SpeechCatalog.resetForTests(CLOCK);
        SpeechCatalog.init(world);
        PronunciationDictionary.init(world);
        assertEquals(2, ManagementState.snapshot().schemaVersion());
        assertTrue(Files.exists(world.resolve("abs_speech/management-state.previous.json")));
        assertEquals(ReviewStatus.APPROVED, PronunciationDictionary.snapshot()
                .find(semanticId, Locale.JAPAN).orElseThrow().reviewStatus());
        assertEquals(SpeechActorRef.player(combined), PronunciationDictionary.snapshot()
                .find(semanticId, Locale.JAPAN).orElseThrow()
                .reviewProvenance().orElseThrow().reviewer());
        assertTrue(ManagementState.snapshot().auditEvents().stream()
                .anyMatch(event -> event.action().equals("pronunciation.review.approved")));
    }

    @Test
    void catalogRegistrationAndReviewAreSeparatedAndProvisionProvenanceAndStaleIsolation() throws Exception {
        String aId = "org.company_a:station.tokyo";
        String bId = "org.company_b:station.tokyo";
        SpeechCatalogEntry aEntry = catalogEntry(aId, 1, SpeechAssetStatus.NEEDS_REVIEW,
                "provider-a", Optional.empty());
        SpeechCatalogEntry bEntry = catalogEntry(bId, 1, SpeechAssetStatus.APPROVED,
                "provider-b", Optional.empty());
        SpeechCatalogEntry otherLocale = new SpeechCatalogEntry(
                key(aId, 1, 1, Locale.ENGLISH), "abs-speech:sha256:" + HASH_B, HASH_B,
                SpeechGranularity.PHRASE, SpeechAssetStatus.APPROVED, SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.of(ManualProductionStatus.IMPORTED), NOW, Map.of("provider", "provider-a"));
        SpeechCatalog.commit(List.of(bEntry, otherLocale));

        assertThrows(SecurityException.class, () -> SpeechCatalog.register(aEntry,
                SpeechActorRef.player(REVIEWER_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW));
        assertThrows(IllegalArgumentException.class, () -> SpeechCatalog.register(
                catalogEntry(aId, 1, SpeechAssetStatus.APPROVED, "provider-a", Optional.empty()),
                SpeechActorRef.player(OP), true, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
        SpeechCatalog.register(aEntry, SpeechActorRef.player(OP), true,
                Optional.of(SpeechScope.organization(ORG_A)), Optional.of(1L), Optional.of("登録"), NOW);
        assertEquals(aEntry, SpeechCatalog.snapshot().findByPersistenceId(aEntry.persistenceId()).orElseThrow());

        assertThrows(SpeechManagementConflict.class, () -> SpeechCatalog.review(
                aEntry.persistenceId(), SpeechCatalog.reviewGeneration(aEntry, ManagementState.snapshot().auditEvents()), SpeechAssetStatus.APPROVED, SpeechActorRef.player(REVIEWER_A),
                false, Optional.empty(), Optional.of(1L), Optional.empty(), NOW));
        // expectedCatalogRevision is the Catalog snapshot revision: 2 after registration.
        assertThrows(SecurityException.class, () -> SpeechCatalog.review(
                aEntry.persistenceId(), SpeechCatalog.reviewGeneration(aEntry, ManagementState.snapshot().auditEvents()), SpeechAssetStatus.APPROVED, SpeechActorRef.player(EDITOR_A),
                false, Optional.empty(), Optional.of(2L), Optional.empty(), NOW));
        SpeechCatalog.review(aEntry.persistenceId(), SpeechCatalog.reviewGeneration(aEntry, ManagementState.snapshot().auditEvents()), SpeechAssetStatus.APPROVED,
                SpeechActorRef.player(REVIEWER_A), false, Optional.of(SpeechScope.organization(ORG_A)),
                Optional.of(2L), Optional.of("確認済み"), NOW);
        SpeechCatalogEntry approved = SpeechCatalog.snapshot().findByPersistenceId(aEntry.persistenceId())
                .orElseThrow();
        assertEquals(SpeechAssetStatus.APPROVED, approved.status());
        assertEquals(SpeechActorRef.player(REVIEWER_A), approved.reviewProvenance().orElseThrow().reviewer());
        assertEquals(new SpeechAuthorizationScope(new SpeechScope(
                SpeechScope.Kind.ORGANIZATION, Optional.of(ORG_A))),
                approved.reviewProvenance().orElseThrow().scope());
        assertThrows(SpeechManagementConflict.class, () -> SpeechCatalog.review(
                aEntry.persistenceId(), SpeechCatalog.reviewGeneration(aEntry, ManagementState.snapshot().auditEvents()), SpeechAssetStatus.REJECTED, SpeechActorRef.player(REVIEWER_A),
                false, Optional.empty(), Optional.empty(), Optional.empty(), NOW));

        // A dictionary revision change in company A/locale ja-JP invalidates only that exact key/locale/revision.
        PronunciationDictionary.edit(pronunciation(aId, "日本橋", "にほんばし", 1, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW);
        PronunciationDictionary.edit(pronunciation(aId, "日本橋", "にっぽんばし", 2, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.of(1L),
                Optional.empty(), NOW);
        assertEquals(SpeechAssetStatus.STALE,
                SpeechCatalog.snapshot().findByPersistenceId(aEntry.persistenceId()).orElseThrow().status());
        assertEquals(SpeechAssetStatus.APPROVED,
                SpeechCatalog.snapshot().find(bEntry.key()).orElseThrow().status());
        assertEquals(SpeechAssetStatus.APPROVED,
                SpeechCatalog.snapshot().find(otherLocale.key()).orElseThrow().status());

        var beforeLateRegistration = ManagementState.snapshot();
        assertThrows(SpeechManagementConflict.class, () -> SpeechCatalog.register(aEntry,
                SpeechActorRef.player(OP), true, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
        assertEquals(beforeLateRegistration, ManagementState.snapshot());

        // System INVALID state update is applied as a delta and preserves other STALE transitions.
        SpeechCatalog.updateStatus(aEntry.persistenceId(), SpeechAssetStatus.INVALID);
        assertEquals(SpeechAssetStatus.INVALID,
                SpeechCatalog.snapshot().findByPersistenceId(aEntry.persistenceId()).orElseThrow().status());
        assertEquals(SpeechAssetStatus.APPROVED,
                SpeechCatalog.snapshot().find(bEntry.key()).orElseThrow().status());
    }

    @Test
    void concurrentEditsOfOneRevisionCommitOnce() throws Exception {
        String id = "org.company_a:station.parallel";
        var actor = SpeechActorRef.player(EDITOR_A);
        var first = pronunciation(id, "駅", "えき", 1, ReviewStatus.UNREVIEWED);
        assertThrows(SpeechManagementConflict.class, () -> PronunciationDictionary.edit(first,
                actor, false, Optional.empty(), Optional.of(0L), Optional.empty(), NOW));
        PronunciationDictionary.edit(first, actor, false, Optional.empty(), Optional.empty(), Optional.empty(), NOW);
        var before = ManagementState.snapshot();
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        var workers = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var results = List.of("えきいち", "えきに").stream().map(reading -> workers.submit(() -> {
                barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
                try {
                    PronunciationDictionary.edit(pronunciation(id, "駅", reading, 2, ReviewStatus.UNREVIEWED),
                            actor, false, Optional.empty(), Optional.of(1L), Optional.empty(), NOW);
                    return 1;
                } catch (SpeechManagementConflict conflict) {
                    return 0;
                }
            })).toList();
            int committed = 0;
            for (var result : results) committed += result.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(1, committed);
            assertEquals(before.revision() + 1, ManagementState.snapshot().revision());
            assertEquals(before.auditEvents().size() + 1, ManagementState.snapshot().auditEvents().size());
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void revokedMembershipExpiredGrantAndRevisionMismatchRejectWithoutAuditOrRevision() throws Exception {
        String semanticId = "org.company_a:race";
        PronunciationDictionary.edit(pronunciation(semanticId, "表示", "ひょうじ", 1, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW);

        // Revoke membership before a subsequent edit commits.
        seed(content -> new ManagementStateContent(content.organizations(),
                content.memberships().stream().filter(m -> !m.playerId().equals(EDITOR_A)).toList(),
                content.grants(), content.ownershipTransfers(), content.catalog(),
                content.pronunciationDictionary()));
        long beforeRevision = ManagementState.snapshot().revision();
        int beforeAudit = ManagementState.snapshot().auditEvents().size();
        assertThrows(SecurityException.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "表示", "ひょうじ", 1, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW));
        assertEquals(beforeRevision, ManagementState.snapshot().revision());
        assertEquals(beforeAudit, ManagementState.snapshot().auditEvents().size());

        // Expired Public grant: allowed at NOW, denied at/after expiry.
        SpeechActorRef integration = new SpeechActorRef(SpeechActorType.INTEGRATION, "transit", "announcer");
        AuthorizationGrant grant = new AuthorizationGrant(UUID.randomUUID(), integration,
                new SpeechAuthorizationScope(SpeechScope.publicScope()),
                Set.of(SpeechPermission.PRONUNCIATION_EDIT), NOW,
                Optional.of(NOW.plusSeconds(60)));
        seed(content -> new ManagementStateContent(content.organizations(), content.memberships(),
                List.of(grant), content.ownershipTransfers(), content.catalog(),
                content.pronunciationDictionary()));
        PronunciationDictionary.edit(pronunciation("public:announce", "案内", "あんない", 1,
                ReviewStatus.UNREVIEWED), integration, false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW);
        long afterGrantRevision = ManagementState.snapshot().revision();
        assertThrows(SecurityException.class, () -> PronunciationDictionary.edit(
                pronunciation("public:announce", "案内", "あんない", 1, ReviewStatus.UNREVIEWED),
                integration, false, Optional.empty(), Optional.empty(), Optional.empty(),
                NOW.plusSeconds(60)));
        assertEquals(afterGrantRevision, ManagementState.snapshot().revision());

        // Revision/resource mismatch is rejected atomically.
        seed(content -> new ManagementStateContent(content.organizations(),
                append(content.memberships(), new OrganizationMembership(ORG_A, EDITOR_A,
                        Set.of(OrganizationRole.EDITOR))), content.grants(),
                content.ownershipTransfers(), content.catalog(), content.pronunciationDictionary()));
        long beforeConflict = ManagementState.snapshot().revision();
        int beforeConflictAudit = ManagementState.snapshot().auditEvents().size();
        assertThrows(SpeechManagementConflict.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "表示2", "ひょうじ2", 2, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(EDITOR_A), false, Optional.empty(), Optional.of(99L),
                Optional.empty(), NOW));
        assertEquals(beforeConflict, ManagementState.snapshot().revision());
        assertEquals(beforeConflictAudit, ManagementState.snapshot().auditEvents().size());
        long stableRevision = ManagementState.snapshot().revision();
        int stableAudit = ManagementState.snapshot().auditEvents().size();
        assertEquals(ReviewStatus.UNREVIEWED, PronunciationDictionary.snapshot()
                .find(semanticId, Locale.JAPAN).orElseThrow().reviewStatus());
        assertEquals(stableRevision, ManagementState.snapshot().revision());
        assertEquals(stableAudit, ManagementState.snapshot().auditEvents().size());
    }

    @Test
    void archivedOrganizationDeniesMutationsAndTombstoneLifecycleDeniesNormally() throws Exception {
        String semanticId = "org.company_a:lifecycle";
        SpeechCatalogEntry catalog = catalogEntry(semanticId, 1, SpeechAssetStatus.NEEDS_REVIEW,
                "provider-a", Optional.empty());
        SpeechCatalog.commit(List.of(catalog));
        PronunciationDictionary.edit(pronunciation(semanticId, "表示", "ひょうじ", 1, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(MANAGER_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW);

        seed(content -> new ManagementStateContent(List.of(
                new Organization(ORG_A, "Company A", OrganizationStatus.ARCHIVED),
                new Organization(ORG_B, "Company B", OrganizationStatus.ACTIVE)),
                content.memberships(), content.grants(), content.ownershipTransfers(),
                content.catalog(), content.pronunciationDictionary()));
        long archivedRevision = ManagementState.snapshot().revision();
        assertThrows(SecurityException.class, () -> SpeechCatalog.review(
                catalog.persistenceId(), SpeechCatalog.reviewGeneration(catalog, ManagementState.snapshot().auditEvents()), SpeechAssetStatus.APPROVED, SpeechActorRef.player(REVIEWER_A),
                false, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
        assertThrows(SecurityException.class, () -> SpeechCatalog.review(
                catalog.persistenceId(), SpeechCatalog.reviewGeneration(catalog, ManagementState.snapshot().auditEvents()), SpeechAssetStatus.APPROVED, SpeechActorRef.player(OP),
                true, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
        assertThrows(SecurityException.class, () -> PronunciationDictionary.review(
                semanticId, Locale.JAPAN, ReviewStatus.APPROVED, SpeechActorRef.player(REVIEWER_A),
                false, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
        assertThrows(SecurityException.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "変更", "へんこう", 2, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(MANAGER_A), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW));
        assertEquals(archivedRevision, ManagementState.snapshot().revision());

        ManagementStateContent tombstoned = new ManagementStateContent(List.of(
                new Organization(ORG_A, "Company A", OrganizationStatus.TOMBSTONED),
                new Organization(ORG_B, "Company B", OrganizationStatus.ACTIVE)),
                ManagementState.snapshot().content().memberships(),
                ManagementState.snapshot().content().grants(),
                ManagementState.snapshot().content().ownershipTransfers(),
                ManagementState.snapshot().content().catalog(),
                ManagementState.snapshot().content().pronunciationDictionary());
        assertThrows(SecurityException.class,
                () -> io.github.liquidcatmofu.abs.authorization.SpeechResourceAuthorization
                        .requireMutableLifecycle(tombstoned, SpeechScope.organization(ORG_A)));
    }

    @Test
    void failedSavePreservesStateAndAudit() throws Exception {
        String semanticId = "org.company_a:failed-save";
        SpeechCatalogEntry catalog = catalogEntry(semanticId, 1, SpeechAssetStatus.NEEDS_REVIEW,
                "provider-a", Optional.empty());
        SpeechCatalog.commit(List.of(catalog));
        Path previous = world.resolve("abs_speech/management-state.previous.json");
        Files.deleteIfExists(previous);
        Files.createDirectory(previous);
        var before = ManagementState.snapshot();
        byte[] disk = Files.readAllBytes(world.resolve("abs_speech/management-state.json"));
        assertThrows(IOException.class, () -> SpeechCatalog.updateStatus(
                catalog.persistenceId(), SpeechAssetStatus.REJECTED));
        assertSame(before, ManagementState.snapshot());
        assertArrayEquals(disk, Files.readAllBytes(world.resolve("abs_speech/management-state.json")));
        assertEquals(before.revision(), ManagementState.snapshot().revision());
        assertEquals(before.auditEvents().size(), ManagementState.snapshot().auditEvents().size());
    }


    void automationAndSystemActionsAuditActorAndDerivedScope() throws Exception {
        SpeechActorRef automation = new SpeechActorRef(SpeechActorType.AUTOMATION, "cc_tweaked", "computer-7");
        AuthorizationGrant grant = new AuthorizationGrant(UUID.randomUUID(), automation,
                new SpeechAuthorizationScope(SpeechScope.publicScope()),
                Set.of(SpeechPermission.PRONUNCIATION_EDIT, SpeechPermission.PRONUNCIATION_REVIEW),
                NOW, Optional.of(NOW.plusSeconds(120)));
        seed(content -> new ManagementStateContent(content.organizations(), content.memberships(),
                append(content.grants(), grant), content.ownershipTransfers(), content.catalog(),
                content.pronunciationDictionary()));
        PronunciationDictionary.edit(pronunciation("public:automation", "自動", "じどう", 1,
                ReviewStatus.UNREVIEWED), automation, false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW);
        var editEvent = ManagementState.snapshot().auditEvents().get(
                ManagementState.snapshot().auditEvents().size() - 1);
        assertEquals(SpeechActorType.AUTOMATION, editEvent.actor().type());
        assertEquals(new SpeechAuthorizationScope(SpeechScope.publicScope()), editEvent.scope());
        PronunciationDictionary.submit("public:automation", Locale.JAPAN, automation, false,
                Optional.empty(), Optional.empty(), Optional.empty(), NOW);
        PronunciationDictionary.review("public:automation", Locale.JAPAN, ReviewStatus.APPROVED,
                automation, false, Optional.empty(), Optional.of(1L), Optional.empty(), NOW);
        PronunciationEntry approved = PronunciationDictionary.snapshot()
                .find("public:automation", Locale.JAPAN).orElseThrow();
        assertEquals(SpeechActorType.AUTOMATION, approved.reviewProvenance().orElseThrow().reviewer().type());
        var reviewEvent = ManagementState.snapshot().auditEvents().get(
                ManagementState.snapshot().auditEvents().size() - 1);
        assertEquals("pronunciation.review.approved", reviewEvent.action());
        assertEquals(SpeechActorType.AUTOMATION, reviewEvent.actor().type());
        assertEquals(new SpeechAuthorizationScope(SpeechScope.publicScope()), reviewEvent.scope());
        SpeechCatalog.commit(List.of(catalogEntry("public:system", 1, SpeechAssetStatus.NEEDS_REVIEW,
                "provider-s", Optional.empty())));
        var systemEvent = ManagementState.snapshot().auditEvents().get(
                ManagementState.snapshot().auditEvents().size() - 1);
        assertEquals(SpeechActorType.SYSTEM, systemEvent.actor().type());
        assertEquals(new SpeechAuthorizationScope(SpeechScope.publicScope()), systemEvent.scope());
    }

    private void seed(UnaryOperator<ManagementStateContent> mutation) throws IOException {
        ManagementState.transact(SYSTEM, GlobalAuthorizationScope.INSTANCE,
                "test.seed", "test", Map.of(), mutation);
    }

    private static <T> List<T> append(List<T> values, T value) {
        List<T> copy = new ArrayList<>(values);
        copy.add(value);
        return copy;
    }

    private static PronunciationEntry pronunciation(String semanticId, String displayText, String reading,
                                                    int revision, ReviewStatus status) {
        return new PronunciationEntry(semanticId, Locale.JAPAN, displayText, reading,
                PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of("accent", 1), revision, status);
    }

    private static SpeechCatalogEntry catalogEntry(String semanticId, int pronunciationRevision,
                                                   SpeechAssetStatus status, String provider,
                                                   Optional<SpeechReviewProvenance> provenance) {
        String hash = status == SpeechAssetStatus.APPROVED ? HASH_A : HASH_B;
        return new SpeechCatalogEntry(key(semanticId, pronunciationRevision, 1), "abs-speech:sha256:" + hash,
                hash, SpeechGranularity.PHRASE, status, SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.of(ManualProductionStatus.IMPORTED), NOW.minusSeconds(60),
                Map.of("provider", provider), provenance);
    }

    private static SpeechAssetKey key(String semanticId, int pronunciationRevision,
                                      int synthesisRevision) {
        return key(semanticId, pronunciationRevision, synthesisRevision, Locale.JAPAN);
    }

    private static SpeechAssetKey key(String semanticId, int pronunciationRevision,
                                      int synthesisRevision, Locale locale) {
        return new SpeechAssetKey(new VoiceProfileId("default"), locale, semanticId,
                pronunciationRevision, synthesisRevision);
    }

    private record ManagementStateSnapshotView(io.github.liquidcatmofu.abs.authorization.ManagementStateSnapshot snapshot) {
        String lastAction() { return snapshot.auditEvents().get(snapshot.auditEvents().size() - 1).action(); }
        AuthorizationScope lastScope() { return snapshot.auditEvents().get(snapshot.auditEvents().size() - 1).scope(); }
    }
}
