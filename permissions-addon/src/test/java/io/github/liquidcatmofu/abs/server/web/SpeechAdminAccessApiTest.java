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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpeechAdminAccessApiTest {
    private static final Instant NOW = Instant.parse("2026-08-10T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final OrganizationId ORG_A = new OrganizationId("company_a");
    private static final OrganizationId ORG_B = new OrganizationId("company_b");
    private static final OrganizationId ORG_EMPTY = new OrganizationId("company_empty");
    private static final OrganizationId ORG_ARCHIVED = new OrganizationId("company_arch");
    private static final OrganizationId ORG_TOMB = new OrganizationId("company_tomb");
    private static final UUID VIEWER_A = UUID.fromString("00000000-0000-0000-0000-000000000401");
    private static final UUID EDITOR_A = UUID.fromString("00000000-0000-0000-0000-000000000402");
    private static final UUID REVIEWER_A = UUID.fromString("00000000-0000-0000-0000-000000000403");
    private static final UUID COMBINED_A = UUID.fromString("00000000-0000-0000-0000-000000000404");
    private static final UUID MANAGER_A = UUID.fromString("00000000-0000-0000-0000-000000000405");
    private static final UUID EDITOR_EMPTY = UUID.fromString("00000000-0000-0000-0000-000000000406");
    private static final UUID REVIEWER_ARCH = UUID.fromString("00000000-0000-0000-0000-000000000407");
    private static final UUID PUBLIC_GRANTEE = UUID.fromString("00000000-0000-0000-0000-000000000408");
    private static final UUID OP = UUID.fromString("00000000-0000-0000-0000-000000000409");
    private static final SpeechActorRef SYSTEM = new SpeechActorRef(SpeechActorType.SYSTEM, "abs", "test");

    @TempDir
    Path world;

    private final Map<UUID, UUID> sessions = new LinkedHashMap<>();
    private SpeechAdminApiHandler handler;
    private SpeechAdminApiHandler expiredHandler;

    @BeforeEach
    void setUp() throws Exception {
        WebSessionStore.clear();
        for (UUID player : List.of(VIEWER_A, EDITOR_A, REVIEWER_A, COMBINED_A, MANAGER_A,
                EDITOR_EMPTY, REVIEWER_ARCH, PUBLIC_GRANTEE, OP)) {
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
        for (int index = 1; index <= 8; index++) {
            Files.write(SpeechAudioAssetStore.getDirectory().resolve(audioHash(index) + ".ogg"),
                    audioBytes(index));
        }
        handler = new SpeechAdminApiHandler(OP::equals, CLOCK);
        expiredHandler = new SpeechAdminApiHandler(OP::equals,
                Clock.fixed(NOW.plusSeconds(3600), ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        WebSessionStore.clear();
        PermissionsTestSupport.clearRegistry();
    }

    @Test
    void accessEndpointReturnsOnlyActorScopesAndServerComputedCapabilities() throws Exception {
        MemoryHttpExchange anonymous = request(null, "GET", "/access");
        handler.handle(anonymous);
        assertEquals(401, anonymous.getResponseCode());

        JsonObject viewer = access(handler, VIEWER_A);
        assertEquals(List.of("public", "org.company_a"), scopeIds(viewer));
        assertScope(viewer, "public", true, false, false, false);
        assertScope(viewer, "org.company_a", true, false, false, false);

        JsonObject editor = access(handler, EDITOR_A);
        assertEquals(List.of("public", "org.company_a"), scopeIds(editor));
        assertScope(editor, "public", true, false, false, false);
        assertScope(editor, "org.company_a", true, true, false, false);
        assertTrue(editor.toString().indexOf("revision") < 0);
        assertTrue(editor.toString().indexOf("updatedAt") < 0);

        JsonObject reviewer = access(handler, REVIEWER_A);
        assertEquals(List.of("public", "org.company_a"), scopeIds(reviewer));
        assertScope(reviewer, "org.company_a", true, false, true, true);

        JsonObject combined = access(handler, COMBINED_A);
        assertScope(combined, "org.company_a", true, true, true, true);

        JsonObject manager = access(handler, MANAGER_A);
        assertScope(manager, "org.company_a", true, true, true, true);

        JsonObject publicGrantee = access(handler, PUBLIC_GRANTEE);
        assertEquals(List.of("public"), scopeIds(publicGrantee));
        assertScope(publicGrantee, "public", true, true, true, false);
        JsonObject expired = access(expiredHandler, PUBLIC_GRANTEE);
        assertScope(expired, "public", true, false, false, false);

        // An otherwise empty active scope is still offered when the actor can edit it.
        JsonObject emptyEditor = access(handler, EDITOR_EMPTY);
        assertEquals(List.of("public", "org.company_empty"), scopeIds(emptyEditor));
        assertScope(emptyEditor, "org.company_empty", true, true, false, false);

        JsonObject archived = access(handler, REVIEWER_ARCH);
        assertEquals(List.of("public", "org.company_arch"), scopeIds(archived));
        JsonObject archivedScope = scope(archived, "org.company_arch");
        assertEquals("ARCHIVED", archivedScope.get("status").getAsString());
        assertScope(archived, "org.company_arch", true, false, false, false);

        JsonObject operator = access(handler, OP);
        assertEquals(List.of("public", "org.company_a", "org.company_arch", "org.company_b",
                "org.company_empty"), scopeIds(operator));
        assertScope(operator, "org.company_a", true, true, true, true);
        assertScope(operator, "org.company_arch", true, false, false, false);
        assertFalse(operator.toString().contains("org.company_tomb"));
        assertFalse(publicGrantee.toString().contains("org.company_b"));
    }

    @Test
    void entryCapabilitiesSeparateEditorReviewerAndArchivedOperations() throws Exception {
        String catalogViewer = call(VIEWER_A, "GET", "/catalog?scope=public", "", 200);
        JsonObject publicApproved = entry(JsonParser.parseString(catalogViewer).getAsJsonObject(), "public:cat.approved");
        assertTrue(publicApproved.get("canPreview").getAsBoolean());
        assertFalse(publicApproved.get("canReview").getAsBoolean());
        assertFalse(publicApproved.get("canViewHistory").getAsBoolean());
        assertFalse(publicApproved.has("generation"));
        assertFalse(publicApproved.has("reviewProvenance"));

        String catalogReviewer = call(REVIEWER_A, "GET", "/catalog?scope=org.company_a", "", 200);
        JsonObject reviewerNeeds = entry(JsonParser.parseString(catalogReviewer).getAsJsonObject(),
                "org.company_a:cat.needs");
        assertTrue(reviewerNeeds.get("canPreview").getAsBoolean());
        assertTrue(reviewerNeeds.get("canReview").getAsBoolean());
        assertTrue(reviewerNeeds.get("canViewHistory").getAsBoolean());
        assertTrue(reviewerNeeds.has("generation"));
        JsonObject reviewerApproved = entry(JsonParser.parseString(catalogReviewer).getAsJsonObject(),
                "org.company_a:cat.approved");
        assertFalse(reviewerApproved.get("canReview").getAsBoolean());
        assertFalse(reviewerApproved.has("generation"));

        String editorCatalog = call(EDITOR_A, "GET", "/catalog?scope=org.company_a", "", 200);
        JsonObject editorApproved = entry(JsonParser.parseString(editorCatalog).getAsJsonObject(),
                "org.company_a:cat.approved");
        assertTrue(editorApproved.get("canPreview").getAsBoolean());
        assertFalse(editorApproved.get("canReview").getAsBoolean());
        assertFalse(editorApproved.get("canViewHistory").getAsBoolean());

        String editorPron = call(EDITOR_A, "GET", "/pronunciations?scope=org.company_a", "", 200);
        JsonObject draft = entry(JsonParser.parseString(editorPron).getAsJsonObject(), "org.company_a:pron.draft");
        assertTrue(draft.get("canEdit").getAsBoolean());
        assertTrue(draft.get("canSubmit").getAsBoolean());
        assertFalse(draft.get("canReview").getAsBoolean());
        assertFalse(draft.get("canViewHistory").getAsBoolean());
        assertFalse(draft.has("reviewProvenance"));
        JsonObject needs = entry(JsonParser.parseString(editorPron).getAsJsonObject(), "org.company_a:pron.needs");
        assertTrue(needs.get("canEdit").getAsBoolean());
        assertFalse(needs.get("canSubmit").getAsBoolean());
        assertFalse(needs.get("canReview").getAsBoolean());

        String reviewerPron = call(REVIEWER_A, "GET", "/pronunciations?scope=org.company_a", "", 200);
        JsonObject reviewerDraft = entry(JsonParser.parseString(reviewerPron).getAsJsonObject(),
                "org.company_a:pron.draft");
        assertFalse(reviewerDraft.get("canEdit").getAsBoolean());
        assertFalse(reviewerDraft.get("canSubmit").getAsBoolean());
        assertFalse(reviewerDraft.get("canReview").getAsBoolean());
        assertTrue(reviewerDraft.get("canViewHistory").getAsBoolean());
        JsonObject reviewerNeedsPron = entry(JsonParser.parseString(reviewerPron).getAsJsonObject(),
                "org.company_a:pron.needs");
        assertFalse(reviewerNeedsPron.get("canEdit").getAsBoolean());
        assertTrue(reviewerNeedsPron.get("canReview").getAsBoolean());

        String combinedPron = call(COMBINED_A, "GET", "/pronunciations?scope=org.company_a", "", 200);
        JsonObject combinedNeeds = entry(JsonParser.parseString(combinedPron).getAsJsonObject(),
                "org.company_a:pron.needs");
        assertTrue(combinedNeeds.get("canEdit").getAsBoolean());
        assertTrue(combinedNeeds.get("canReview").getAsBoolean());

        String archivedPron = call(REVIEWER_ARCH, "GET", "/pronunciations?scope=org.company_arch", "", 200);
        JsonObject archivedEntry = entry(JsonParser.parseString(archivedPron).getAsJsonObject(),
                "org.company_arch:pron.approved");
        assertFalse(archivedEntry.get("canEdit").getAsBoolean());
        assertFalse(archivedEntry.get("canSubmit").getAsBoolean());
        assertFalse(archivedEntry.get("canReview").getAsBoolean());
    }

    @Test
    void emptyScopeCanBeCreatedAndArchivedScopeStillRejectsMutation() throws Exception {
        assertEquals(403, status(REVIEWER_ARCH, "POST", "/pronunciations",
                "{\"semanticId\":\"org.company_arch:blocked\",\"locale\":\"ja-JP\","
                        + "\"displayText\":\"不可\",\"reading\":\"ふか\",\"strategy\":\"PHRASE_DICTIONARY\","
                        + "\"providerNotation\":\"\",\"providerOverrides\":{},\"revision\":1,"
                        + "\"scope\":\"org.company_arch\"}"));

        String created = call(EDITOR_EMPTY, "POST", "/pronunciations?scope=org.company_empty",
                "{\"semanticId\":\"org.company_empty:new.item\",\"locale\":\"ja-JP\","
                        + "\"displayText\":\"新規\",\"reading\":\"しんき\",\"strategy\":\"PHRASE_DICTIONARY\","
                        + "\"providerNotation\":\"\",\"providerOverrides\":{},\"revision\":1,"
                        + "\"scope\":\"org.company_empty\"}", 200);
        assertTrue(created.contains("org.company_empty:new.item"));
        PronunciationEntry stored = PronunciationDictionary.snapshot()
                .find("org.company_empty:new.item", Locale.JAPAN).orElseThrow();
        assertEquals(ReviewStatus.UNREVIEWED, stored.reviewStatus());
    }

    private ManagementStateContent seededContent() {
        List<Organization> organizations = List.of(
                new Organization(ORG_A, "Company A", OrganizationStatus.ACTIVE),
                new Organization(ORG_B, "Company B", OrganizationStatus.ACTIVE),
                new Organization(ORG_EMPTY, "Empty Company", OrganizationStatus.ACTIVE),
                new Organization(ORG_ARCHIVED, "Archived Company", OrganizationStatus.ARCHIVED),
                new Organization(ORG_TOMB, "Tomb Company", OrganizationStatus.TOMBSTONED));
        List<OrganizationMembership> memberships = List.of(
                new OrganizationMembership(ORG_A, VIEWER_A, Set.of(OrganizationRole.VIEWER)),
                new OrganizationMembership(ORG_A, EDITOR_A, Set.of(OrganizationRole.EDITOR)),
                new OrganizationMembership(ORG_A, REVIEWER_A, Set.of(OrganizationRole.REVIEWER)),
                new OrganizationMembership(ORG_A, COMBINED_A,
                        Set.of(OrganizationRole.EDITOR, OrganizationRole.REVIEWER)),
                new OrganizationMembership(ORG_A, MANAGER_A, Set.of(OrganizationRole.MANAGER)),
                new OrganizationMembership(ORG_EMPTY, EDITOR_EMPTY, Set.of(OrganizationRole.EDITOR)),
                new OrganizationMembership(ORG_ARCHIVED, REVIEWER_ARCH,
                        Set.of(OrganizationRole.REVIEWER)));
        List<AuthorizationGrant> grants = List.of(new AuthorizationGrant(UUID.randomUUID(),
                SpeechActorRef.player(PUBLIC_GRANTEE),
                new SpeechAuthorizationScope(SpeechScope.publicScope()),
                Set.of(SpeechPermission.PRONUNCIATION_EDIT, SpeechPermission.PRONUNCIATION_REVIEW),
                NOW, Optional.of(NOW.plusSeconds(60))));
        List<SpeechCatalogEntry> catalog = new ArrayList<>();
        catalog.add(catalogEntry("org.company_a:cat.approved", 1, SpeechAssetStatus.APPROVED));
        catalog.add(catalogEntry("org.company_a:cat.needs", 2, SpeechAssetStatus.NEEDS_REVIEW));
        catalog.add(catalogEntry("public:cat.approved", 3, SpeechAssetStatus.APPROVED));
        catalog.add(catalogEntry("public:cat.needs", 4, SpeechAssetStatus.NEEDS_REVIEW));
        catalog.add(catalogEntry("org.company_arch:cat.approved", 5, SpeechAssetStatus.APPROVED));
        catalog.add(catalogEntry("org.company_tomb:cat.approved", 6, SpeechAssetStatus.APPROVED));
        List<PronunciationEntry> pronunciations = List.of(
                new PronunciationEntry("org.company_a:pron.approved", Locale.JAPAN, "日本橋", "にほんばし",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nh", Map.of("accent", 1), 1,
                        ReviewStatus.APPROVED),
                new PronunciationEntry("org.company_a:pron.needs", Locale.JAPAN, "日本橋", "にっぽんばし",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nh", Map.of("accent", 1), 1,
                        ReviewStatus.NEEDS_REVIEW),
                new PronunciationEntry("org.company_a:pron.draft", Locale.JAPAN, "日本橋", "にほんばしD",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nh", Map.of("accent", 1), 1,
                        ReviewStatus.UNREVIEWED),
                new PronunciationEntry("public:pron.approved", Locale.JAPAN, "日本橋", "にほんばしP",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nhP", Map.of("accent", 3), 1,
                        ReviewStatus.APPROVED),
                new PronunciationEntry("public:pron.draft", Locale.JAPAN, "日本橋", "にほんばしPD",
                        PronunciationStrategy.PHRASE_DICTIONARY, "nhP", Map.of("accent", 3), 1,
                        ReviewStatus.UNREVIEWED),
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

    private SpeechCatalogEntry catalogEntry(String semanticId, int hashIndex, SpeechAssetStatus status) {
        String hash = audioHash(hashIndex);
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                semanticId, 1, 1);
        return new SpeechCatalogEntry(key, "abs-speech:sha256:" + hash, hash,
                SpeechGranularity.PHRASE, status, SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.of(ManualProductionStatus.IMPORTED), NOW.minusSeconds(120),
                Map.of("provider", "prov"));
    }

    private static byte[] audioBytes(int value) {
        return new byte[] {'O', 'g', 'g', 'S', (byte) value, 7, 8};
    }

    private static String audioHash(int value) {
        return AudioContent.sha256(audioBytes(value));
    }

    private JsonObject access(SpeechAdminApiHandler active, UUID player) throws Exception {
        return JsonParser.parseString(call(active, player, "GET", "/access", "", 200)).getAsJsonObject();
    }

    private static List<String> scopeIds(JsonObject access) {
        List<String> ids = new ArrayList<>();
        access.getAsJsonArray("scopes").forEach(item ->
                ids.add(item.getAsJsonObject().get("scope").getAsString()));
        return ids;
    }

    private static JsonObject scope(JsonObject access, String id) {
        for (var item : access.getAsJsonArray("scopes")) {
            JsonObject value = item.getAsJsonObject();
            if (value.get("scope").getAsString().equals(id)) return value;
        }
        throw new AssertionError("missing scope " + id);
    }

    private static void assertScope(JsonObject access, String id, boolean view, boolean edit,
                                    boolean reviewPron, boolean reviewCatalog) {
        JsonObject value = scope(access, id);
        assertEquals(view, value.get("canView").getAsBoolean(), id + " view");
        assertEquals(edit, value.get("canEditPronunciations").getAsBoolean(), id + " edit");
        assertEquals(reviewPron, value.get("canReviewPronunciations").getAsBoolean(), id + " pron review");
        assertEquals(reviewCatalog, value.get("canReviewCatalog").getAsBoolean(), id + " catalog review");
    }

    private static JsonObject entry(JsonObject response, String semanticId) {
        for (var item : response.getAsJsonArray("entries")) {
            JsonObject entry = item.getAsJsonObject();
            if (entry.get("semanticId").getAsString().equals(semanticId)) return entry;
        }
        throw new AssertionError("missing entry " + semanticId);
    }

    private MemoryHttpExchange request(UUID player, String method, String path) {
        return request(player, method, path, "");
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

    private int status(UUID player, String method, String path, String body) throws Exception {
        return status(handler, player, method, path, body);
    }

    private int status(SpeechAdminApiHandler active, UUID player, String method, String path, String body)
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
}
