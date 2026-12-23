package io.github.liquidcatmofu.abs.server.web;

import io.github.liquidcatmofu.abs.permissions.PermissionsTestSupport;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.authorization.AuthorizationGrant;
import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.ManagementStateContent;
import io.github.liquidcatmofu.abs.authorization.ManagementStateStore;
import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationMembership;
import io.github.liquidcatmofu.abs.authorization.OrganizationRole;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.SpeechScope;
import io.github.liquidcatmofu.abs.server.SpeechAudioAssetStore;
import io.github.liquidcatmofu.abs.speech.ManualProductionStatus;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionary;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.PronunciationEntry;
import io.github.liquidcatmofu.abs.speech.PronunciationStrategy;
import io.github.liquidcatmofu.abs.speech.ReviewStatus;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKey;
import io.github.liquidcatmofu.abs.speech.SpeechAssetOrigin;
import io.github.liquidcatmofu.abs.speech.SpeechAssetStatus;
import io.github.liquidcatmofu.abs.speech.SpeechCatalog;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogEntry;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechGranularity;
import io.github.liquidcatmofu.abs.speech.SpeechManagementConflict;
import io.github.liquidcatmofu.abs.speech.SpeechReviewProvenance;
import io.github.liquidcatmofu.abs.speech.VoiceProfileId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class SpeechAdminApiAuthorizationTest {
    private static final Instant NOW = Instant.parse("2026-08-10T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final OrganizationId ORG_A = new OrganizationId("company_a");
    private static final OrganizationId ORG_B = new OrganizationId("company_b");
    private static final OrganizationId ORG_ARCHIVED = new OrganizationId("company_arch");
    private static final OrganizationId ORG_TOMB = new OrganizationId("company_tomb");
    private static final UUID VIEWER_A = UUID.fromString("00000000-0000-0000-0000-000000000201");
    private static final UUID EDITOR_A = UUID.fromString("00000000-0000-0000-0000-000000000202");
    private static final UUID REVIEWER_A = UUID.fromString("00000000-0000-0000-0000-000000000203");
    private static final UUID VIEWER_B = UUID.fromString("00000000-0000-0000-0000-000000000204");
    private static final UUID REVIEWER_B = UUID.fromString("00000000-0000-0000-0000-000000000205");
    private static final UUID REVIEWER_ARCH = UUID.fromString("00000000-0000-0000-0000-000000000206");
    private static final UUID VIEWER_TOMB = UUID.fromString("00000000-0000-0000-0000-000000000207");
    private static final UUID PUBLIC_GRANTEE = UUID.fromString("00000000-0000-0000-0000-000000000208");
    private static final UUID COMBINED_A = UUID.fromString("00000000-0000-0000-0000-000000000209");
    private static final UUID OP = UUID.fromString("00000000-0000-0000-0000-000000000210");
    private static final SpeechActorRef SYSTEM = new SpeechActorRef(SpeechActorType.SYSTEM, "abs", "test");

    @TempDir
    Path world;

    private final Map<UUID, UUID> sessions = new LinkedHashMap<>();
    private SpeechAdminApiHandler handler;
    private SpeechAdminApiHandler expiredHandler;

    @BeforeEach
    void setUp() throws Exception {
        WebSessionStore.clear();
        for (UUID player : List.of(VIEWER_A, EDITOR_A, REVIEWER_A, VIEWER_B, REVIEWER_B,
                REVIEWER_ARCH, VIEWER_TOMB, PUBLIC_GRANTEE, COMBINED_A, OP)) {
            sessions.put(player, WebSessionStore.createSession(player));
        }
        ManagementStateStore store = ManagementStateStore.open(world, CLOCK);
        store.transact(SYSTEM, GlobalAuthorizationScope.INSTANCE, "test.seed", "test", Map.of(),
                content -> seededContent());
        ManagementState.resetForTests(CLOCK);
        SpeechCatalog.init(world);
        PronunciationDictionary.init(world);
        SpeechAudioAssetStore.init(world);
        PermissionsTestSupport.installDetailed();
        for (int index = 1; index <= 10; index++) {
            Files.write(SpeechAudioAssetStore.getDirectory().resolve(audioHash(index) + ".ogg"),
                    audioBytes(index));
        }
        handler = new SpeechAdminApiHandler(OP::equals, CLOCK);
        expiredHandler = new SpeechAdminApiHandler(OP::equals, Clock.fixed(NOW.plusSeconds(3600), ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        WebSessionStore.clear();
        PermissionsTestSupport.clearRegistry();
    }

    @Test
    void detailedModeKeepsAvailableCatalogEntriesUnapprovedForGeneralReaders() throws Exception {
        SpeechCatalogEntry available = catalogEntry("org.company_a:cat.available", 1,
                SpeechAssetStatus.AVAILABLE, "provA", Optional.empty());
        SpeechCatalog.commit(List.of(available));
        String availableId = available.persistenceId();

        assertFalse(semanticIds(entries(call(VIEWER_A, "GET", "/catalog", "", 200)))
                .contains("org.company_a:cat.available"));
        assertFalse(semanticIds(entries(call(EDITOR_A, "GET", "/catalog", "", 200)))
                .contains("org.company_a:cat.available"));
        assertTrue(semanticIds(entries(call(REVIEWER_A, "GET", "/catalog", "", 200)))
                .contains("org.company_a:cat.available"));
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/" + availableId, ""));
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/" + availableId + "/preview", ""));
        assertEquals(404, rawStatus(EDITOR_A, "GET", "/catalog/" + availableId, ""));
        assertEquals(404, rawStatus(EDITOR_A, "GET", "/catalog/" + availableId + "/preview", ""));
        assertEquals(200, rawStatus(REVIEWER_A, "GET", "/catalog/" + availableId, ""));
        assertEquals(200, rawStatus(REVIEWER_A, "GET", "/catalog/" + availableId + "/preview", ""));
        assertEquals(200, rawStatus(VIEWER_A, "GET",
                "/catalog/" + catalogId("org.company_a:cat.approved") + "/preview", ""));
    }

    @Test
    void authenticationCsrfAndAnonymousAccessAreEnforced() throws Exception {
        MemoryHttpExchange anonymous = request(null, "GET", "/catalog", "");
        handler.handle(anonymous);
        assertEquals(401, anonymous.getResponseCode());

        MemoryHttpExchange anonymousMine = request(null, "GET", "/pronunciations/detail?semanticId=public:pron.approved&locale=ja-JP", "");
        handler.handle(anonymousMine);
        assertEquals(401, anonymousMine.getResponseCode());

        MemoryHttpExchange noCsrf = request(EDITOR_A, "POST", "/pronunciations",
                "{\"semanticId\":\"org.company_a:csrf\",\"locale\":\"ja-JP\",\"displayText\":\"x\","
                        + "\"reading\":\"y\",\"strategy\":\"PHRASE_DICTIONARY\",\"revision\":1}");
        noCsrf.getRequestHeaders().remove(WebAuthHelper.CSRF_HEADER);
        handler.handle(noCsrf);
        assertEquals(403, noCsrf.getResponseCode());

        MemoryHttpExchange malformed = request(EDITOR_A, "POST", "/pronunciations", "{bad-json");
        handler.handle(malformed);
        assertEquals(400, malformed.getResponseCode());

        MemoryHttpExchange viewer = request(VIEWER_A, "GET", "/catalog", "");
        handler.handle(viewer);
        assertEquals(200, viewer.getResponseCode());
    }

    @Test
    void listsDetailsSearchPreviewProvidersAndHistoryFilterScopeRolesAndReviewStatus() throws Exception {
        JsonArray viewerCatalog = entries(call(VIEWER_A, "GET", "/catalog", "", 200));
        assertEquals(Set.of("org.company_a:cat.approved", "public:cat.approved"),
                semanticIds(viewerCatalog));
        JsonArray viewerPronunciations = entries(call(VIEWER_A, "GET", "/pronunciations", "", 200));
        assertEquals(Set.of("org.company_a:pron.approved", "public:pron.approved"),
                semanticIds(viewerPronunciations));

        JsonArray editorCatalog = entries(call(EDITOR_A, "GET", "/catalog", "", 200));
        assertEquals(Set.of("org.company_a:cat.approved", "public:cat.approved"),
                semanticIds(editorCatalog));
        String editorPronunciations = call(EDITOR_A, "GET", "/pronunciations", "", 200);
        JsonArray editorEntries = entries(editorPronunciations);
        assertEquals(Set.of("org.company_a:pron.approved", "org.company_a:pron.needs",
                "org.company_a:pron.draft", "public:pron.approved"), semanticIds(editorEntries));
        JsonObject editorNeeds = entry(editorEntries, "org.company_a:pron.needs");
        assertEquals("日本橋", editorNeeds.get("displayText").getAsString());
        assertEquals("にっぽんばし", editorNeeds.get("reading").getAsString());
        assertEquals("nh", editorNeeds.get("providerNotation").getAsString());
        assertTrue(editorNeeds.has("providerOverrides"));
        assertFalse(editorPronunciations.contains("reviewProvenance"));
        assertFalse(editorPronunciations.contains("reviewerType"));
        assertFalse(editorPronunciations.contains("資料確認"));

        JsonArray reviewerCatalog = entries(call(REVIEWER_A, "GET", "/catalog", "", 200));
        assertEquals(Set.of("org.company_a:cat.approved", "org.company_a:cat.needs",
                "public:cat.approved"), semanticIds(reviewerCatalog));
        String reviewerCatalogBody = call(REVIEWER_A, "GET", "/catalog", "", 200);
        assertTrue(reviewerCatalogBody.contains("reviewProvenance"));
        assertFalse(reviewerCatalogBody.contains("org.company_b:"));
        assertFalse(reviewerCatalogBody.contains("public:cat.needs"));
        assertFalse(reviewerCatalogBody.contains("station.legacy"));
        assertFalse(reviewerCatalogBody.contains("company_arch"));
        assertFalse(reviewerCatalogBody.contains("company_tomb"));

        JsonArray reviewerPronunciations = entries(call(REVIEWER_A, "GET", "/pronunciations", "", 200));
        assertEquals(Set.of("org.company_a:pron.approved", "org.company_a:pron.needs",
                "org.company_a:pron.draft", "public:pron.approved"), semanticIds(reviewerPronunciations));
        assertTrue(call(REVIEWER_A, "GET", "/pronunciations", "", 200).contains("reviewProvenance"));

        JsonArray reviewerB = entries(call(REVIEWER_B, "GET", "/catalog", "", 200));
        assertEquals(Set.of("org.company_b:cat.approved", "org.company_b:cat.needs",
                "public:cat.approved"), semanticIds(reviewerB));

        JsonArray publicEntries = entries(call(PUBLIC_GRANTEE, "GET", "/pronunciations", "", 200));
        assertEquals(Set.of("public:pron.approved", "public:pron.draft"), semanticIds(publicEntries));

        // Scope query filtering and search never reveal hidden counts or entries.
        assertEquals(Set.of("org.company_a:cat.approved"), semanticIds(entries(
                call(VIEWER_A, "GET", "/catalog?scope=org.company_a", "", 200))));
        assertEquals(Set.of(), semanticIds(entries(
                call(VIEWER_A, "GET", "/catalog?scope=org.company_b", "", 200))));
        assertEquals(Set.of("public:cat.approved"), semanticIds(entries(
                call(VIEWER_A, "GET", "/catalog?scope=public", "", 200))));
        assertEquals(Set.of(), semanticIds(entries(
                call(VIEWER_A, "GET", "/catalog/search?q=cat.needs", "", 200))));
        assertEquals(Set.of("org.company_a:cat.needs"), semanticIds(entries(
                call(REVIEWER_A, "GET", "/catalog/search?q=company_a:cat.needs", "", 200))));
        assertFalse(call(VIEWER_A, "GET", "/catalog/search?q=company_a", "", 200)
                .contains("org.company_a:cat.needs"));
        assertEquals(Set.of(), semanticIds(entries(
                call(VIEWER_B, "GET", "/catalog?scope=org.company_a", "", 200))));

        String providers = call(VIEWER_A, "GET", "/providers", "", 200);
        assertTrue(providers.contains("provA"));
        assertTrue(providers.contains("provPublic"));
        assertFalse(providers.contains("provB"));
        assertFalse(providers.contains("provLegacy"));

        String aApprovedId = catalogId("org.company_a:cat.approved");
        String aNeedsId = catalogId("org.company_a:cat.needs");
        String bApprovedId = catalogId("org.company_b:cat.approved");
        String legacyId = catalogId("station.legacy");
        String tombId = catalogId("org.company_tomb:cat.approved");
        String archivedNeedsId = catalogId("org.company_arch:cat.needs");

        // Direct keys compare hidden/missing/malformed without leaking existence.
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/" + aNeedsId, ""));
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/" + bApprovedId, ""));
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/" + legacyId, ""));
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/" + "0".repeat(64), ""));
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/not-a-key", ""));
        assertEquals(200, rawStatus(VIEWER_A, "GET", "/catalog/" + aApprovedId, ""));
        assertEquals(200, rawStatus(OP, "GET", "/catalog/" + legacyId, ""));
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/" + aApprovedId + "?scope=org.company_b", ""));

        // Preview: approved for viewer, unapproved denied for editor, candidate allowed for reviewer.
        assertEquals(200, rawStatus(VIEWER_A, "GET", "/catalog/" + aApprovedId + "/preview", ""));
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/" + aNeedsId + "/preview", ""));
        assertEquals(404, rawStatus(EDITOR_A, "GET", "/catalog/" + aNeedsId + "/preview", ""));
        assertEquals(200, rawStatus(REVIEWER_A, "GET", "/catalog/" + aNeedsId + "/preview", ""));
        assertEquals(404, rawStatus(REVIEWER_A, "GET", "/catalog/" + bApprovedId + "/preview", ""));
        assertEquals(404, rawStatus(REVIEWER_A, "GET", "/catalog/" + legacyId + "/preview", ""));
        assertEquals(200, rawStatus(OP, "GET", "/catalog/" + legacyId + "/preview", ""));
        assertEquals(404, rawStatus(REVIEWER_ARCH, "GET", "/catalog/" + archivedNeedsId + "/preview", ""));
        assertEquals(404, rawStatus(OP, "GET", "/catalog/" + tombId + "/preview", ""));

        // Review history is reviewer/OP-only and sanitized; invalid transitions and editor attempts are denied.
        assertEquals(404, rawStatus(EDITOR_A, "GET", "/catalog/" + aNeedsId + "/history", ""));
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/" + aNeedsId + "/history", ""));
        assertEquals(404, rawStatus(REVIEWER_A, "GET", "/catalog/" + bApprovedId + "/history", ""));
        assertEquals(404, rawStatus(EDITOR_A, "PATCH", "/catalog/" + aNeedsId,
                "{\"status\":\"APPROVED\"}"));
        assertEquals(409, rawStatus(REVIEWER_A, "PATCH", "/catalog/" + aApprovedId,
                "{\"status\":\"REJECTED\"}"));
        String reviewed = call(REVIEWER_A, "PATCH", "/catalog/" + aNeedsId,
                "{\"status\":\"APPROVED\",\"expectedGeneration\":\"" + generation(aNeedsId) + "\",\"reason\":\"資料確認\"}", 200);
        assertTrue(reviewed.contains("reviewProvenance"));
        String history = call(REVIEWER_A, "GET", "/catalog/" + aNeedsId + "/history", "", 200);
        assertTrue(history.contains("catalog.review.approved"));
        assertTrue(history.contains("資料確認"));
        assertTrue(history.contains("\"actorType\":\"PLAYER\""));
        assertFalse(history.contains(REVIEWER_A.toString()));
        assertEquals(404, rawStatus(VIEWER_A, "GET", "/catalog/" + aNeedsId + "/history", ""));

        // Pronunciation submit/review generates sanitized history.
        call(EDITOR_A, "POST", "/pronunciations/submit",
                "{\"semanticId\":\"org.company_a:pron.draft\",\"locale\":\"ja-JP\"}", 200);
        assertEquals(403, rawStatus(EDITOR_A, "POST", "/pronunciations/review",
                "{\"semanticId\":\"org.company_a:pron.draft\",\"locale\":\"ja-JP\",\"action\":\"APPROVE\"}"));
        call(REVIEWER_A, "POST", "/pronunciations/review",
                "{\"semanticId\":\"org.company_a:pron.draft\",\"locale\":\"ja-JP\","
                        + "\"action\":\"APPROVE\",\"expectedRevision\":1,\"reason\":\"確認\"}", 200);
        assertEquals(404, rawStatus(EDITOR_A, "GET",
                "/pronunciations/history?semanticId=org.company_a:pron.draft&locale=ja-JP", ""));
        String ph = call(REVIEWER_A, "GET",
                "/pronunciations/history?semanticId=org.company_a:pron.draft&locale=ja-JP", "", 200);
        assertTrue(ph.contains("pronunciation.review.approved"));
        assertTrue(ph.contains("pronunciation.submit"));
        assertFalse(ph.contains(REVIEWER_A.toString()));
        assertFalse(ph.contains(EDITOR_A.toString()));
    }

    @Test
    void editsSubmitReviewSeparatedAndCatalogRegistrationRequiresOp() throws Exception {
        String base = "\"semanticId\":\"org.company_a:work.flow\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"日本橋\",\"reading\":\"にほんばし\","
                + "\"strategy\":\"PHRASE_DICTIONARY\",\"providerNotation\":\"nh\","
                + "\"providerOverrides\":{\"accent\":1}";
        String created = call(EDITOR_A, "POST", "/pronunciations",
                "{" + base + ",\"revision\":1,\"reviewStatus\":\"UNREVIEWED\"}", 200);
        assertTrue(created.contains("org.company_a:work.flow"));
        assertFalse(created.contains("reviewProvenance"));
        assertEquals(ReviewStatus.UNREVIEWED, PronunciationDictionary.snapshot()
                .find("org.company_a:work.flow", Locale.JAPAN).orElseThrow().reviewStatus());

        long revisionBefore = ManagementState.snapshot().revision();
        int auditBefore = ManagementState.snapshot().auditEvents().size();
        assertEquals(403, rawStatus(EDITOR_A, "POST", "/pronunciations",
                "{" + base + ",\"revision\":1,\"reviewStatus\":\"APPROVED\"}"));
        assertEquals(revisionBefore, ManagementState.snapshot().revision());
        assertEquals(auditBefore, ManagementState.snapshot().auditEvents().size());

        call(EDITOR_A, "POST", "/pronunciations/submit",
                "{\"semanticId\":\"org.company_a:work.flow\",\"locale\":\"ja-JP\","
                        + "\"scope\":\"org.company_a\"}", 200);
        assertEquals(403, rawStatus(REVIEWER_A, "POST", "/pronunciations",
                "{" + base + ",\"reading\":\"にっぽんばし\",\"revision\":2,\"reviewStatus\":\"UNREVIEWED\"}"));
        String approved = call(REVIEWER_A, "POST", "/pronunciations/review",
                "{\"semanticId\":\"org.company_a:work.flow\",\"locale\":\"ja-JP\","
                        + "\"action\":\"APPROVE\",\"expectedRevision\":1,\"reason\":\"資料確認\"}", 200);
        assertTrue(approved.contains("\"scope\":\"org.company_a\""));
        assertTrue(approved.contains("\"reviewerType\":\"PLAYER\""));
        assertTrue(approved.contains("資料確認"));
        assertEquals(ReviewStatus.APPROVED, PronunciationDictionary.snapshot()
                .find("org.company_a:work.flow", Locale.JAPAN).orElseThrow().reviewStatus());
        assertEquals(SpeechActorRef.player(REVIEWER_A), PronunciationDictionary.snapshot()
                .find("org.company_a:work.flow", Locale.JAPAN).orElseThrow()
                .reviewProvenance().orElseThrow().reviewer());

        // Partial text edit keeps revision and resets approval; partial reading edit bumps and resets.
        String textEdited = call(EDITOR_A, "PATCH", "/pronunciations",
                "{\"semanticId\":\"org.company_a:work.flow\",\"locale\":\"ja-JP\","
                        + "\"displayText\":\"日本橋（新）\"}", 200);
        assertFalse(textEdited.contains("reviewProvenance"));
        PronunciationEntry afterText = PronunciationDictionary.snapshot()
                .find("org.company_a:work.flow", Locale.JAPAN).orElseThrow();
        assertEquals(ReviewStatus.UNREVIEWED, afterText.reviewStatus());
        assertEquals(2, afterText.revision());
        assertTrue(afterText.reviewProvenance().isEmpty());
        assertEquals("日本橋（新）", afterText.displayText());

        call(EDITOR_A, "PATCH", "/pronunciations",
                "{\"semanticId\":\"org.company_a:work.flow\",\"locale\":\"ja-JP\","
                        + "\"reading\":\"にっぽんばし\"}", 200);
        PronunciationEntry afterReading = PronunciationDictionary.snapshot()
                .find("org.company_a:work.flow", Locale.JAPAN).orElseThrow();
        assertEquals(3, afterReading.revision());
        assertEquals("にっぽんばし", afterReading.reading());
        assertEquals(ReviewStatus.UNREVIEWED, afterReading.reviewStatus());
        assertThrows(SpeechManagementConflict.class, () -> PronunciationDictionary.review(
                "org.company_a:work.flow", Locale.JAPAN, ReviewStatus.APPROVED,
                SpeechActorRef.player(REVIEWER_A), false, Optional.empty(),
                Optional.of(3L), Optional.empty(), NOW));

        // Scope validation and supplied scope matching on create/update.
        String validBody = "{\"semanticId\":\"org.company_a:scope.test\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"駅\",\"reading\":\"えき\",\"strategy\":\"PHRASE_DICTIONARY\","
                + "\"providerNotation\":\"\",\"providerOverrides\":{},\"revision\":1,"
                + "\"reviewStatus\":\"UNREVIEWED\"";
        assertEquals(400, rawStatus(EDITOR_A, "POST", "/pronunciations",
                validBody + ",\"scope\":\"org.company_b\"}"));
        assertEquals(400, rawStatus(EDITOR_A, "POST", "/pronunciations",
                "{\"semanticId\":\"org.unknown:scope.test\",\"locale\":\"ja-JP\","
                        + "\"displayText\":\"駅\",\"reading\":\"えき\",\"strategy\":\"PHRASE_DICTIONARY\","
                        + "\"revision\":1,\"reviewStatus\":\"UNREVIEWED\"}"));
        assertEquals(400, rawStatus(OP, "POST", "/pronunciations",
                "{\"semanticId\":\"station.unscoped\",\"locale\":\"ja-JP\","
                        + "\"displayText\":\"駅\",\"reading\":\"えき\",\"strategy\":\"PHRASE_DICTIONARY\","
                        + "\"revision\":1,\"reviewStatus\":\"UNREVIEWED\"}"));
        assertEquals(403, rawStatus(EDITOR_A, "POST", "/pronunciations",
                "{\"semanticId\":\"public:scope.test\",\"locale\":\"ja-JP\","
                        + "\"displayText\":\"駅\",\"reading\":\"えき\",\"strategy\":\"PHRASE_DICTIONARY\","
                        + "\"revision\":1,\"reviewStatus\":\"UNREVIEWED\"}"));
        call(EDITOR_A, "POST", "/pronunciations", validBody + ",\"scope\":\"org.company_a\"}", 200);

        // Catalog manual registration: only authenticated OP, reviewer only reviews.
        String registration = "{\"voiceProfile\":\"default\",\"locale\":\"ja-JP\","
                + "\"semanticId\":\"org.company_a:cat.manual\",\"pronunciationRevision\":1,"
                + "\"synthesisProfileRevision\":1,\"contentHash\":\"" + "c".repeat(64) + "\","
                + "\"granularity\":\"PHRASE\",\"status\":\"NEEDS_REVIEW\","
                + "\"origin\":\"MANUAL_IMPORT\",\"manualProductionStatus\":\"IMPORTED\","
                + "\"metadata\":{\"provider\":\"provManual\"}}";
        assertEquals(403, rawStatus(REVIEWER_A, "POST", "/catalog", registration));
        assertEquals(400, rawStatus(OP, "POST", "/catalog",
                registration.replace("NEEDS_REVIEW", "APPROVED")));
        call(OP, "POST", "/catalog", registration, 200);
        String manualId = catalogId("org.company_a:cat.manual");
        assertNotNull(manualId);
        call(OP, "PATCH", "/catalog/" + manualId,
                "{\"status\":\"APPROVED\",\"expectedGeneration\":\"" + generation(manualId) + "\"}", 200);

        // Legacy entries are only reachable via separate OP recovery; identity is unchanged.
        String legacyId = catalogId("station.legacy");
        assertEquals(403, rawStatus(REVIEWER_A, "PATCH", "/legacy/catalog/" + legacyId,
                "{\"status\":\"NEEDS_REVIEW\"}"));
        assertEquals(400, rawStatus(OP, "PATCH", "/catalog/" + legacyId,
                "{\"status\":\"NEEDS_REVIEW\"}"));
        call(OP, "PATCH", "/legacy/catalog/" + legacyId,
                "{\"status\":\"NEEDS_REVIEW\",\"reason\":\"旧データ調査\"}", 200);
        SpeechCatalogEntry recovered = SpeechCatalog.snapshot().findByPersistenceId(legacyId).orElseThrow();
        assertEquals("station.legacy", recovered.key().semanticId());
        assertEquals(legacyId, recovered.persistenceId());
        assertEquals(SpeechAssetStatus.NEEDS_REVIEW, recovered.status());
        String legacyPron = "{\"semanticId\":\"station.legacy-ja\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"旧\",\"reading\":\"きゅう2\",\"strategy\":\"PHRASE_DICTIONARY\","
                + "\"providerNotation\":\"\",\"providerOverrides\":{},\"revision\":2,"
                + "\"reviewStatus\":\"UNREVIEWED\"}";
        assertEquals(403, rawStatus(EDITOR_A, "POST", "/legacy/pronunciations", legacyPron));
        call(OP, "POST", "/legacy/pronunciations", legacyPron, 200);
        assertEquals("station.legacy-ja", PronunciationDictionary.snapshot()
                .find("station.legacy-ja", Locale.JAPAN).orElseThrow().semanticId());
    }

    @Test
    void archivedTombstonedGrantExpiryAndMultipleRolesStayBound() throws Exception {
        assertEquals(404, rawStatus(REVIEWER_ARCH, "GET",
                "/catalog/" + catalogId("org.company_arch:cat.needs"), ""));
        String archList = call(REVIEWER_ARCH, "GET", "/catalog", "", 200);
        assertEquals(Set.of("org.company_arch:cat.approved", "public:cat.approved"),
                semanticIds(entries(archList)));
        assertFalse(archList.contains("org.company_arch:cat.needs"));
        assertEquals(200, rawStatus(REVIEWER_ARCH, "GET", "/catalog/"
                + catalogId("org.company_arch:cat.approved") + "/preview", ""));
        long archivedRevision = ManagementState.snapshot().revision();
        assertEquals(404, rawStatus(REVIEWER_ARCH, "PATCH", "/catalog/"
                + catalogId("org.company_arch:cat.needs"), "{\"status\":\"APPROVED\"}"));
        assertEquals(403, rawStatus(OP, "PATCH", "/catalog/"
                + catalogId("org.company_arch:cat.needs"), "{\"status\":\"APPROVED\"}"));
        assertEquals(archivedRevision, ManagementState.snapshot().revision());

        assertEquals(404, rawStatus(VIEWER_TOMB, "GET",
                "/catalog/" + catalogId("org.company_tomb:cat.approved"), ""));
        assertEquals(Set.of("public:cat.approved"),
                semanticIds(entries(call(VIEWER_TOMB, "GET", "/catalog", "", 200))));
        String tombKey = catalogId("org.company_tomb:cat.approved");
        assertFalse(call(OP, "GET", "/catalog", "", 200).contains("company_tomb:cat.approved"));
        assertEquals(200, rawStatus(OP, "GET", "/catalog/" + tombKey + "/history", ""));
        assertEquals(404, rawStatus(VIEWER_TOMB, "GET", "/catalog/" + tombKey + "/history", ""));
        assertEquals(403, rawStatus(OP, "PATCH", "/catalog/" + tombKey,
                "{\"status\":\"APPROVED\"}"));

        // A dictionary-only reviewer must not inherit Catalog history access.
        assertEquals(404, rawStatus(PUBLIC_GRANTEE, "GET",
                "/catalog/" + catalogId("public:cat.approved") + "/history", ""));
        // Public grant active at NOW, expired in the second handler.
        assertTrue(call(PUBLIC_GRANTEE, "GET", "/pronunciations", "", 200)
                .contains("public:pron.draft"));
        assertFalse(call(expiredHandler, PUBLIC_GRANTEE, "GET", "/pronunciations", "", 200)
                .contains("public:pron.draft"));
        long beforeExpired = ManagementState.snapshot().revision();
        assertEquals(403, rawStatus(expiredHandler, PUBLIC_GRANTEE, "PATCH", "/pronunciations",
                "{\"semanticId\":\"public:pron.draft\",\"locale\":\"ja-JP\","
                        + "\"displayText\":\"変更\"}"));
        assertEquals(beforeExpired, ManagementState.snapshot().revision());

        // Grant revocation immediately removes edit/review access.
        ManagementState.transact(SYSTEM, GlobalAuthorizationScope.INSTANCE,
                "test.revoke", "test", Map.of(), content -> new ManagementStateContent(
                        content.organizations(), content.memberships(), List.of(),
                        content.ownershipTransfers(), content.catalog(),
                        content.pronunciationDictionary()));
        assertFalse(call(PUBLIC_GRANTEE, "GET", "/pronunciations", "", 200)
                .contains("public:pron.draft"));
        assertEquals(403, rawStatus(PUBLIC_GRANTEE, "PATCH", "/pronunciations",
                "{\"semanticId\":\"public:pron.draft\",\"locale\":\"ja-JP\","
                        + "\"displayText\":\"変更\"}"));

        // Multiple roles are evaluated as a union for the same scope; submit and review remain separate.
        String combinedBody = "{\"semanticId\":\"org.company_a:combined\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"連携\",\"reading\":\"れんけい\",\"strategy\":\"PHRASE_DICTIONARY\","
                + "\"providerNotation\":\"\",\"providerOverrides\":{},\"revision\":1,"
                + "\"reviewStatus\":\"UNREVIEWED\"}";
        assertEquals(409, rawStatus(COMBINED_A, "POST", "/pronunciations",
                combinedBody.replace("UNREVIEWED", "APPROVED")));
        call(COMBINED_A, "POST", "/pronunciations", combinedBody, 200);
        call(COMBINED_A, "POST", "/pronunciations/submit",
                "{\"semanticId\":\"org.company_a:combined\",\"locale\":\"ja-JP\"}", 200);
        call(COMBINED_A, "POST", "/pronunciations/review",
                "{\"semanticId\":\"org.company_a:combined\",\"locale\":\"ja-JP\",\"action\":\"APPROVE\",\"expectedRevision\":1}", 200);
        assertEquals(ReviewStatus.APPROVED, PronunciationDictionary.snapshot()
                .find("org.company_a:combined", Locale.JAPAN).orElseThrow().reviewStatus());
        assertEquals(SpeechActorRef.player(COMBINED_A), PronunciationDictionary.snapshot()
                .find("org.company_a:combined", Locale.JAPAN).orElseThrow()
                .reviewProvenance().orElseThrow().reviewer());
    }

    private ManagementStateContent seededContent() {
        List<Organization> organizations = List.of(
                new Organization(ORG_A, "Company A", OrganizationStatus.ACTIVE),
                new Organization(ORG_B, "Company B", OrganizationStatus.ACTIVE),
                new Organization(ORG_ARCHIVED, "Archived Company", OrganizationStatus.ARCHIVED),
                new Organization(ORG_TOMB, "Tomb Company", OrganizationStatus.TOMBSTONED));
        List<OrganizationMembership> memberships = List.of(
                new OrganizationMembership(ORG_A, VIEWER_A, Set.of(OrganizationRole.VIEWER)),
                new OrganizationMembership(ORG_A, EDITOR_A, Set.of(OrganizationRole.EDITOR)),
                new OrganizationMembership(ORG_A, REVIEWER_A, Set.of(OrganizationRole.REVIEWER)),
                new OrganizationMembership(ORG_A, COMBINED_A,
                        Set.of(OrganizationRole.EDITOR, OrganizationRole.REVIEWER)),
                new OrganizationMembership(ORG_B, VIEWER_B, Set.of(OrganizationRole.VIEWER)),
                new OrganizationMembership(ORG_B, REVIEWER_B, Set.of(OrganizationRole.REVIEWER)),
                new OrganizationMembership(ORG_ARCHIVED, REVIEWER_ARCH,
                        Set.of(OrganizationRole.REVIEWER)),
                new OrganizationMembership(ORG_TOMB, VIEWER_TOMB, Set.of(OrganizationRole.VIEWER)));
        SpeechAuthorizationScope orgA = new SpeechAuthorizationScope(SpeechScope.organization(ORG_A));
        SpeechReviewProvenance approvedProvenance = new SpeechReviewProvenance(
                SpeechActorRef.player(REVIEWER_A), orgA, NOW.minusSeconds(60), Optional.of("資料確認"));
        List<AuthorizationGrant> grants = List.of(new AuthorizationGrant(UUID.randomUUID(),
                SpeechActorRef.player(PUBLIC_GRANTEE),
                new SpeechAuthorizationScope(SpeechScope.publicScope()),
                Set.of(SpeechPermission.PRONUNCIATION_EDIT, SpeechPermission.PRONUNCIATION_REVIEW),
                NOW, Optional.of(NOW.plusSeconds(60))));
        List<SpeechCatalogEntry> catalog = new ArrayList<>();
        catalog.add(catalogEntry("org.company_a:cat.approved", 1, SpeechAssetStatus.APPROVED,
                "provA", Optional.of(approvedProvenance)));
        catalog.add(catalogEntry("org.company_a:cat.needs", 2, SpeechAssetStatus.NEEDS_REVIEW,
                "provA", Optional.empty()));
        catalog.add(catalogEntry("org.company_b:cat.approved", 3, SpeechAssetStatus.APPROVED,
                "provB", Optional.empty()));
        catalog.add(catalogEntry("org.company_b:cat.needs", 4, SpeechAssetStatus.NEEDS_REVIEW,
                "provB", Optional.empty()));
        catalog.add(catalogEntry("public:cat.approved", 5, SpeechAssetStatus.APPROVED,
                "provPublic", Optional.empty()));
        catalog.add(catalogEntry("public:cat.needs", 6, SpeechAssetStatus.NEEDS_REVIEW,
                "provPublic", Optional.empty()));
        catalog.add(catalogEntry("station.legacy", 7, SpeechAssetStatus.APPROVED,
                "provLegacy", Optional.empty()));
        catalog.add(catalogEntry("org.company_arch:cat.approved", 8, SpeechAssetStatus.APPROVED,
                "provArch", Optional.empty()));
        catalog.add(catalogEntry("org.company_arch:cat.needs", 9, SpeechAssetStatus.NEEDS_REVIEW,
                "provArch", Optional.empty()));
        catalog.add(catalogEntry("org.company_tomb:cat.approved", 10, SpeechAssetStatus.APPROVED,
                "provTomb", Optional.empty()));

        List<PronunciationEntry> pronunciations = List.of(
                new PronunciationEntry("org.company_a:pron.approved", Locale.JAPAN, "日本橋", "にほんばし",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nh", Map.of("accent", 1), 1,
                        ReviewStatus.APPROVED, Optional.of(approvedProvenance)),
                new PronunciationEntry("org.company_a:pron.needs", Locale.JAPAN, "日本橋", "にっぽんばし",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nh", Map.of("accent", 1), 1,
                        ReviewStatus.NEEDS_REVIEW),
                new PronunciationEntry("org.company_a:pron.draft", Locale.JAPAN, "日本橋", "にほんばしD",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nh", Map.of("accent", 1), 1,
                        ReviewStatus.UNREVIEWED),
                new PronunciationEntry("org.company_b:pron.approved", Locale.JAPAN, "日本橋", "B",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nhB", Map.of("accent", 2), 1,
                        ReviewStatus.APPROVED),
                new PronunciationEntry("org.company_b:pron.needs", Locale.JAPAN, "日本橋", "B2",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nhB", Map.of("accent", 2), 1,
                        ReviewStatus.NEEDS_REVIEW),
                new PronunciationEntry("public:pron.approved", Locale.JAPAN, "日本橋", "にほんばしP",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nhP", Map.of("accent", 3), 1,
                        ReviewStatus.APPROVED),
                new PronunciationEntry("public:pron.draft", Locale.JAPAN, "日本橋", "にほんばしPD",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nhP", Map.of("accent", 3), 1,
                        ReviewStatus.UNREVIEWED),
                new PronunciationEntry("station.legacy-ja", Locale.JAPAN, "旧", "きゅう",
                        PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of(), 1,
                        ReviewStatus.APPROVED),
                new PronunciationEntry("org.company_arch:pron.approved", Locale.JAPAN, "旧線", "きゅうせん",
                        PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of(), 1,
                        ReviewStatus.APPROVED),
                new PronunciationEntry("org.company_tomb:pron.approved", Locale.JAPAN, "廃線", "はいせん",
                        PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of(), 1,
                        ReviewStatus.APPROVED));

        return new ManagementStateContent(organizations, memberships, grants, List.of(),
                new SpeechCatalogSnapshot(1, 1, 1, NOW, catalog),
                new PronunciationDictionarySnapshot(1, 1, NOW, pronunciations));
    }

    private SpeechCatalogEntry catalogEntry(String semanticId, int hashIndex, SpeechAssetStatus status,
                                            String provider, Optional<SpeechReviewProvenance> provenance) {
        String hash = audioHash(hashIndex);
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                semanticId, 1, 1);
        return new SpeechCatalogEntry(key, "abs-speech:sha256:" + hash, hash,
                SpeechGranularity.PHRASE, status, SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.of(ManualProductionStatus.IMPORTED), NOW.minusSeconds(120), Map.of("provider", provider),
                provenance);
    }

    private static byte[] audioBytes(int value) {
        return new byte[] {'O', 'g', 'g', 'S', (byte) value, 7, 8};
    }

    private static String audioHash(int value) {
        return AudioContent.sha256(audioBytes(value));
    }

    private String generation(String id) throws Exception {
        return JsonParser.parseString(call(REVIEWER_A, "GET", "/catalog/" + id, "", 200))
                .getAsJsonObject().get("generation").getAsString();
    }

    @Test
    void reviewsRequireTheViewedVersionEvenAfterReplacementAndResubmission() throws Exception {
        String key = catalogId("org.company_a:cat.needs");
        String old = generation(key);
        String path = "/catalog/" + key;
        String approve = "{\"status\":\"APPROVED\",\"expectedGeneration\":\"" + old + "\"}";
        var original = SpeechCatalog.snapshot().findByPersistenceId(key).orElseThrow();
        var replacement = catalogEntry(original.key().semanticId(), 19, SpeechAssetStatus.NEEDS_REVIEW,
                "replacement", Optional.empty());
        SpeechCatalog.register(replacement, SpeechActorRef.player(OP), true, Optional.empty(),
                Optional.empty(), Optional.empty(), NOW);
        var before = ManagementState.snapshot();
        assertEquals(409, rawStatus(REVIEWER_A, "PATCH", path, approve));
        assertEquals(409, rawStatus(REVIEWER_A, "PATCH", path, "{\"status\":\"APPROVED\"}"));
        assertEquals(before, ManagementState.snapshot());
        SpeechCatalog.register(original, SpeechActorRef.player(OP), true, Optional.empty(),
                Optional.empty(), Optional.empty(), NOW);
        before = ManagementState.snapshot();
        assertEquals(409, rawStatus(REVIEWER_A, "PATCH", path, approve));
        assertEquals(before, ManagementState.snapshot());
        call(REVIEWER_A, "PATCH", path, approve.replace(old, generation(key)), 200);

        String target = "{\"semanticId\":\"org.company_a:pron.draft\",\"locale\":\"ja-JP\"";
        call(EDITOR_A, "POST", "/pronunciations/submit", target + "}", 200);
        var viewed = JsonParser.parseString(call(REVIEWER_A, "GET",
                "/pronunciations/detail?semanticId=org.company_a:pron.draft&locale=ja-JP", "", 200));
        assertEquals(1, viewed.getAsJsonObject().get("revision").getAsInt());
        call(EDITOR_A, "PATCH", "/pronunciations", target + ",\"reading\":\"edited\"}", 200);
        call(EDITOR_A, "POST", "/pronunciations/submit", target + "}", 200);
        String review = target + ",\"action\":\"APPROVE\"";
        before = ManagementState.snapshot();
        for (String suffix : List.of("}", ",\"expectedRevision\":1}")) {
            assertEquals(409, rawStatus(REVIEWER_A, "POST", "/pronunciations/review", review + suffix));
            assertEquals(before, ManagementState.snapshot());
        }
        call(REVIEWER_A, "POST", "/pronunciations/review", review + ",\"expectedRevision\":2}", 200);
    }

    private String catalogId(String semanticId) {
        return SpeechCatalog.snapshot().entries().stream()
                .filter(entry -> entry.key().semanticId().equals(semanticId))
                .findFirst().orElseThrow().persistenceId();
    }

    private MemoryHttpExchange request(UUID player, String method, String path, String body) {
        MemoryHttpExchange exchange = new MemoryHttpExchange(method, URI.create("/api/speech" + path),
                body.getBytes(StandardCharsets.UTF_8));
        if (player != null) {
            exchange.getRequestHeaders().set("Cookie",
                    WebAuthHelper.sessionCookieHeader(sessions.get(player)));
        }
        exchange.getRequestHeaders().set("Content-Type", "application/json");
        if (!"GET".equals(method)) exchange.getRequestHeaders().set(WebAuthHelper.CSRF_HEADER, "1");
        return exchange;
    }

    private int rawStatus(UUID player, String method, String path, String body) throws Exception {
        return rawStatus(handler, player, method, path, body);
    }

    private int rawStatus(SpeechAdminApiHandler active, UUID player, String method, String path, String body)
            throws Exception {
        MemoryHttpExchange exchange = request(player, method, path, body);
        active.handle(exchange);
        return exchange.getResponseCode();
    }

    private String call(UUID player, String method, String path, String body, int expected) throws Exception {
        return call(handler, player, method, path, body, expected);
    }

    private String call(SpeechAdminApiHandler active, UUID player, String method, String path,
                        String body, int expected) throws Exception {
        MemoryHttpExchange exchange = request(player, method, path, body);
        active.handle(exchange);
        String response = new String(exchange.responseBytes(), StandardCharsets.UTF_8);
        assertEquals(expected, exchange.getResponseCode(), response);
        return response;
    }

    private static JsonArray entries(String response) {
        return JsonParser.parseString(response).getAsJsonObject().getAsJsonArray("entries");
    }

    private static Set<String> semanticIds(JsonArray entries) {
        Set<String> values = new java.util.TreeSet<>();
        entries.forEach(item -> values.add(item.getAsJsonObject().get("semanticId").getAsString()));
        return values;
    }

    private static JsonObject entry(JsonArray entries, String semanticId) {
        for (var item : entries) {
            JsonObject object = item.getAsJsonObject();
            if (object.get("semanticId").getAsString().equals(semanticId)) return object;
        }
        throw new AssertionError("missing " + semanticId);
    }
}
