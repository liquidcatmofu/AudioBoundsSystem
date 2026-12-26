package io.github.liquidcatmofu.abs.server.web;

import io.github.liquidcatmofu.abs.permissions.PermissionsTestSupport;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.authorization.AuthorizationGrant;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.permissions.PermissionsAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.ManagementStateContent;
import io.github.liquidcatmofu.abs.authorization.ManagementStateSnapshot;
import io.github.liquidcatmofu.abs.authorization.ManagementStateStore;
import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationMembership;
import io.github.liquidcatmofu.abs.authorization.OrganizationRole;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.authorization.SpeechAccessHandle;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationDecision;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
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
import io.github.liquidcatmofu.abs.speech.SpeechMutationContext;
import io.github.liquidcatmofu.abs.speech.SpeechMutationGuard;
import io.github.liquidcatmofu.abs.speech.VoiceProfileId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class SpeechAdminHardeningTest {
    private static final Instant NOW = Instant.parse("2026-08-10T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final OrganizationId ORG_A = new OrganizationId("company_a");
    private static final OrganizationId ORG_B = new OrganizationId("company_b");
    private static final UUID OP = UUID.fromString("00000000-0000-0000-0000-000000000301");
    private static final UUID VIEWER_A = UUID.fromString("00000000-0000-0000-0000-000000000302");
    private static final UUID EDITOR_A = UUID.fromString("00000000-0000-0000-0000-000000000303");
    private static final UUID REVIEWER_A = UUID.fromString("00000000-0000-0000-0000-000000000304");
    private static final UUID PUBLIC_EDITOR = UUID.fromString("00000000-0000-0000-0000-000000000305");
    private static final SpeechActorRef SYSTEM = new SpeechActorRef(SpeechActorType.SYSTEM, "abs", "test");
    private static final byte[] PREVIEW_BYTES = new byte[] {'O', 'g', 'g', 'S', 9, 9, 9};
    private static final String PREVIEW_HASH = AudioContent.sha256(PREVIEW_BYTES);

    @TempDir
    Path world;

    private final Map<UUID, UUID> sessions = new LinkedHashMap<>();
    private TestClock clock;

    @BeforeEach
    void setUp() throws Exception {
        WebSessionStore.clear();
        clock = new TestClock(NOW);
        for (UUID player : List.of(OP, VIEWER_A, EDITOR_A, REVIEWER_A, PUBLIC_EDITOR)) {
            sessions.put(player, WebSessionStore.createSession(player));
        }
        ManagementStateStore store = ManagementStateStore.open(world, CLOCK);
        store.transact(SYSTEM, GlobalAuthorizationScope.INSTANCE, "test.seed", "test", Map.of(),
                content -> seededContent());
        ManagementState.resetForTests(clock);
        SpeechCatalog.init(world);
        PronunciationDictionary.init(world);
        SpeechAudioAssetStore.init(world);
        PermissionsTestSupport.installDetailed();
        Files.write(SpeechAudioAssetStore.getDirectory().resolve(PREVIEW_HASH + ".ogg"), PREVIEW_BYTES);
    }

    @AfterEach
    void tearDown() {
        WebSessionStore.clear();
        PermissionsTestSupport.clearRegistry();
    }

    @Test
    void listUsesOneSnapshotCachesAccessPerScopeAndOmitsGlobalRevision() throws Exception {
        CountingAuthorization counting = new CountingAuthorization();
        Function<UUID, Optional<Boolean>> lookup = id -> Optional.of(id.equals(OP));
        SpeechAdminApiHandler handler = new SpeechAdminApiHandler(lookup, counting, CLOCK);
        MemoryHttpExchange viewer = request(VIEWER_A, "GET", "/catalog", "");
        handler.handle(viewer);
        assertEquals(200, viewer.getResponseCode());
        String viewerBody = response(viewer);
        JsonObject viewerJson = JsonParser.parseString(viewerBody).getAsJsonObject();
        assertFalse(viewerJson.has("revision"));
        assertFalse(viewerJson.has("updatedAt"));
        assertEquals(Set.of("org.company_a:cat.preview", "org.company_a:cat.one",
                        "org.company_a:cat.two", "public:cat.one", "public:cat.two"),
                semanticIds(viewerJson));
        assertFalse(viewerBody.contains("org.company_b:cat.secret"));
        assertEquals(3, counting.issued, "one cached access handle per distinct scope per request");

        MemoryHttpExchange op = request(OP, "GET", "/catalog", "");
        handler.handle(op);
        assertEquals(200, op.getResponseCode());
        assertTrue(JsonParser.parseString(response(op)).getAsJsonObject().has("revision"));
    }

    @Test
    void previewVerifiesActualHashAndRevalidatesCurrentOperatorAndSession() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Function<UUID, Optional<Boolean>> normal = id -> Optional.of(id.equals(OP));
        SpeechAdminApiHandler handler = new SpeechAdminApiHandler(normal, CLOCK);
        String keyId = catalogId("org.company_a:cat.preview");
        assertEquals(200, status(handler, OP, "GET", "/catalog/" + keyId + "/preview", ""));

        Path file = SpeechAudioAssetStore.getDirectory().resolve(PREVIEW_HASH + ".ogg");
        byte[] corrupt = new byte[] {'O', 'g', 'g', 'S', 1, 1, 1};
        Files.write(file, corrupt);
        assertEquals(404, status(handler, OP, "GET", "/catalog/" + keyId + "/preview", ""));
        assertArrayEquals(corrupt, Files.readAllBytes(file));
        Files.write(file, PREVIEW_BYTES);

        // OP status changes between admission and post-read revalidation.
        Function<UUID, Optional<Boolean>> revokedAfterAdmission = id -> {
            int call = calls.incrementAndGet();
            return Optional.of(call == 1 && id.equals(OP));
        };
        SpeechAdminApiHandler revokedHandler = new SpeechAdminApiHandler(revokedAfterAdmission, CLOCK);
        assertEquals(404, status(revokedHandler, OP, "GET", "/catalog/" + keyId + "/preview", ""));

        // Session invalidated after the initial admission check.
        UUID token = sessions.get(OP);
        AtomicInteger sessionCalls = new AtomicInteger();
        Function<UUID, Optional<Boolean>> logoutAfterAdmission = id -> {
            if (sessionCalls.incrementAndGet() == 1) WebSessionStore.invalidate(token);
            return Optional.of(id.equals(OP));
        };
        SpeechAdminApiHandler logoutHandler = new SpeechAdminApiHandler(logoutAfterAdmission, CLOCK);
        assertEquals(404, status(logoutHandler, OP, "GET", "/catalog/" + keyId + "/preview", ""));
        assertArrayEquals(PREVIEW_BYTES, Files.readAllBytes(file));
    }

    @Test
    void mutationRechecksSessionOperatorAndClockInsideTransaction() throws Exception {
        String base = "{\"semanticId\":\"org.company_a:mutation\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"表示\",\"reading\":\"ひょうじ\",\"strategy\":\"PHRASE_DICTIONARY\","
                + "\"providerNotation\":\"\",\"providerOverrides\":{},\"revision\":1,"
                + "\"reviewStatus\":\"UNREVIEWED\"}";

        // Session logout between admission and commit.
        UUID token = sessions.get(OP);
        AtomicInteger sessionCalls = new AtomicInteger();
        Function<UUID, Optional<Boolean>> logoutOnAdmission = id -> {
            if (sessionCalls.incrementAndGet() == 2) WebSessionStore.invalidate(token);
            return Optional.of(id.equals(OP));
        };
        SpeechAdminApiHandler logoutHandler = new SpeechAdminApiHandler(logoutOnAdmission, CLOCK);
        var before = ManagementState.snapshot();
        assertEquals(401, status(logoutHandler, OP, "POST", "/pronunciations", base));
        assertSame(before, ManagementState.snapshot());
        assertTrue(PronunciationDictionary.snapshot().entries().stream()
                .noneMatch(entry -> entry.semanticId().equals("org.company_a:mutation")));
        sessions.put(OP, WebSessionStore.createSession(OP));

        // OP revoked between admission and commit registration.
        AtomicInteger opCalls = new AtomicInteger();
        Function<UUID, Optional<Boolean>> revokeInFlight = id -> {
            int call = opCalls.incrementAndGet();
            return Optional.of(call <= 2 && id.equals(OP));
        };
        SpeechAdminApiHandler revokedHandler = new SpeechAdminApiHandler(revokeInFlight, CLOCK);
        String registration = "{\"voiceProfile\":\"default\",\"locale\":\"ja-JP\","
                + "\"semanticId\":\"org.company_a:revoked-register\",\"pronunciationRevision\":1,"
                + "\"synthesisProfileRevision\":1,\"contentHash\":\"" + "d".repeat(64) + "\","
                + "\"granularity\":\"PHRASE\",\"status\":\"NEEDS_REVIEW\",\"origin\":\"MANUAL_IMPORT\"}";
        before = ManagementState.snapshot();
        assertEquals(403, status(revokedHandler, OP, "POST", "/catalog", registration));
        assertSame(before, ManagementState.snapshot());

        // Grant expires between admission and commit using the trusted current clock.
        clock.set(NOW);
        AtomicInteger grantCalls = new AtomicInteger();
        Function<UUID, Optional<Boolean>> advanceClockAtCommit = id -> {
            int call = grantCalls.incrementAndGet();
            if (call == 3) clock.set(NOW.plusSeconds(10));
            return Optional.of(false);
        };
        SpeechAdminApiHandler expiryHandler = new SpeechAdminApiHandler(advanceClockAtCommit, clock);
        String publicBody = "{\"semanticId\":\"public:mutation-expiry\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"表示\",\"reading\":\"ひょうじ\",\"strategy\":\"PHRASE_DICTIONARY\","
                + "\"providerNotation\":\"\",\"providerOverrides\":{},\"revision\":1,"
                + "\"reviewStatus\":\"UNREVIEWED\"}";
        before = ManagementState.snapshot();
        assertEquals(403, status(expiryHandler, PUBLIC_EDITOR, "POST", "/pronunciations", publicBody));
        assertSame(before, ManagementState.snapshot());
    }

    @Test
    void hiddenPartialPatchDoesNotLeakExistenceAndSameRevisionContentEditIsRejected() throws Exception {
        Function<UUID, Optional<Boolean>> lookup = id -> Optional.of(id.equals(OP));
        SpeechAdminApiHandler handler = new SpeechAdminApiHandler(lookup, CLOCK);
        String hiddenExisting = "{\"semanticId\":\"org.company_b:secret\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"変更\"}";
        String hiddenMissing = "{\"semanticId\":\"org.company_b:missing\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"変更\"}";
        MemoryHttpExchange existing = request(EDITOR_A, "PATCH", "/pronunciations", hiddenExisting);
        handler.handle(existing);
        MemoryHttpExchange missing = request(EDITOR_A, "PATCH", "/pronunciations", hiddenMissing);
        handler.handle(missing);
        assertEquals(403, existing.getResponseCode());
        assertEquals(403, missing.getResponseCode());
        assertEquals(response(existing), response(missing));

        String create = "{\"semanticId\":\"org.company_a:partial\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"旧表示\",\"reading\":\"きゅう\",\"strategy\":\"PHRASE_DICTIONARY\","
                + "\"providerNotation\":\"\",\"providerOverrides\":{},\"revision\":1,"
                + "\"reviewStatus\":\"UNREVIEWED\"}";
        assertEquals(200, status(handler, EDITOR_A, "POST", "/pronunciations", create));
        assertEquals(400, status(handler, EDITOR_A, "PATCH", "/pronunciations",
                "{\"semanticId\":\"org.company_a:partial\",\"locale\":\"ja-JP\","
                        + "\"displayText\":\"新表示\",\"revision\":1}"));
        assertEquals(200, status(handler, EDITOR_A, "PATCH", "/pronunciations",
                "{\"semanticId\":\"org.company_a:partial\",\"locale\":\"ja-JP\","
                        + "\"displayText\":\"新表示\"}"));
        PronunciationEntry edited = PronunciationDictionary.snapshot()
                .find("org.company_a:partial", Locale.JAPAN).orElseThrow();
        assertEquals(2, edited.revision());
        assertEquals(ReviewStatus.UNREVIEWED, edited.reviewStatus());
        assertEquals("新表示", edited.displayText());
    }

    @Test
    void untrustedActorAndReviewInputIsRejected() throws Exception {
        Function<UUID, Optional<Boolean>> lookup = id -> Optional.of(id.equals(OP));
        SpeechAdminApiHandler handler = new SpeechAdminApiHandler(lookup, CLOCK);
        var before = ManagementState.snapshot();
        String body = "{\"semanticId\":\"org.company_a:untrusted\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"表示\",\"reading\":\"ひょうじ\",\"strategy\":\"PHRASE_DICTIONARY\","
                + "\"providerNotation\":\"\",\"providerOverrides\":{},\"revision\":1,"
                + "\"reviewStatus\":\"UNREVIEWED\",\"reviewer\":\"OP\"}";
        assertEquals(400, status(handler, EDITOR_A, "POST", "/pronunciations", body));
        assertEquals(400, status(handler, REVIEWER_A, "POST", "/pronunciations/review",
                "{\"semanticId\":\"org.company_a:obs\",\"locale\":\"ja-JP\","
                        + "\"action\":\"APPROVE\",\"actor\":\"OP\"}"));
        assertEquals(400, status(handler, REVIEWER_A, "PATCH", "/catalog/"
                + catalogId("org.company_a:cat.preview"), "{\"status\":\"APPROVED\",\"operator\":true}"));
        assertEquals(400, status(handler, VIEWER_A, "GET", "/catalog?operator=true", ""));
        assertSame(before, ManagementState.snapshot());
    }

    @Test
    void admissionObservedStateComparesUnchangedTargetsWithoutExpectedRevision() throws Exception {
        SpeechActorRef editor = SpeechActorRef.player(EDITOR_A);
        SpeechActorRef reviewer = SpeechActorRef.player(REVIEWER_A);
        SpeechActorRef operator = SpeechActorRef.player(OP);
        SpeechMutationGuard editorGuard = SpeechMutationGuard.fixed(editor, false, NOW);
        SpeechMutationGuard reviewerGuard = SpeechMutationGuard.fixed(reviewer, false, NOW);
        SpeechMutationGuard opGuard = SpeechMutationGuard.fixed(operator, true, NOW);

        String semanticId = "org.company_a:obs-flow";
        PronunciationDictionarySnapshot base = PronunciationDictionary.snapshot();
        PronunciationDictionary.edit(pronunciation(semanticId, "表示1", "ひょうじ1", 1),
                editor, editorGuard, Optional.empty(), Optional.empty(), false, Optional.empty(),
                Optional.empty());
        PronunciationEntry old = PronunciationDictionary.snapshot()
                .find(semanticId, Locale.JAPAN).orElseThrow();
        PronunciationDictionary.edit(pronunciation(semanticId, "表示2", "ひょうじ2", 2),
                editor, editorGuard, Optional.empty(), Optional.empty(), false, Optional.empty(),
                Optional.empty());
        long revision = ManagementState.snapshot().revision();
        int audit = ManagementState.snapshot().auditEvents().size();
        assertThrows(SpeechManagementConflict.class, () -> PronunciationDictionary.edit(
                pronunciation(semanticId, "表示3", "ひょうじ3", 3), editor, editorGuard,
                Optional.empty(), Optional.empty(), true, Optional.of(old), Optional.empty()));
        assertThrows(SpeechManagementConflict.class, () -> PronunciationDictionary.submit(
                semanticId, Locale.JAPAN, editor, editorGuard, Optional.empty(), Optional.empty(),
                true, Optional.of(old), Optional.empty()));
        assertThrows(SpeechManagementConflict.class, () -> PronunciationDictionary.review(
                semanticId, Locale.JAPAN, ReviewStatus.APPROVED, reviewer, reviewerGuard,
                Optional.empty(), Optional.empty(), true, Optional.of(old), Optional.empty()));
        assertEquals(revision, ManagementState.snapshot().revision());
        assertEquals(audit, ManagementState.snapshot().auditEvents().size());

        String catalogSemantic = "org.company_a:obs-cat";
        SpeechCatalogEntry oldEntry = catalogEntry(catalogSemantic, "6".repeat(64), SpeechAssetStatus.NEEDS_REVIEW,
                Optional.empty());
        SpeechCatalog.commit(List.of(oldEntry));
        SpeechCatalog.updateStatus(oldEntry.persistenceId(), SpeechAssetStatus.REJECTED);
        revision = ManagementState.snapshot().revision();
        audit = ManagementState.snapshot().auditEvents().size();
        assertThrows(SpeechManagementConflict.class, () -> SpeechCatalog.register(
                catalogEntry(catalogSemantic, "6".repeat(64), SpeechAssetStatus.NEEDS_REVIEW, Optional.empty()),
                operator, opGuard, Optional.empty(), Optional.empty(), true,
                Optional.of(oldEntry), Optional.empty()));
        assertThrows(SpeechManagementConflict.class, () -> SpeechCatalog.review(
                oldEntry.persistenceId(), SpeechCatalog.reviewGeneration(oldEntry, ManagementState.snapshot().auditEvents()), SpeechAssetStatus.APPROVED, operator, opGuard,
                Optional.empty(), Optional.empty(), true, Optional.of(oldEntry), Optional.empty()));
        assertEquals(revision, ManagementState.snapshot().revision());
        assertEquals(audit, ManagementState.snapshot().auditEvents().size());
    }

    private static PronunciationEntry pronunciation(String semanticId, String displayText, String reading,
                                                    int revision) {
        return new PronunciationEntry(semanticId, Locale.JAPAN, displayText, reading,
                PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of(), revision, ReviewStatus.UNREVIEWED);
    }

    private ManagementStateContent seededContent() {
        List<Organization> organizations = List.of(
                new Organization(ORG_A, "Company A", OrganizationStatus.ACTIVE),
                new Organization(ORG_B, "Company B", OrganizationStatus.ACTIVE));
        List<OrganizationMembership> memberships = List.of(
                new OrganizationMembership(ORG_A, VIEWER_A, Set.of(OrganizationRole.VIEWER)),
                new OrganizationMembership(ORG_A, EDITOR_A, Set.of(OrganizationRole.EDITOR)),
                new OrganizationMembership(ORG_A, REVIEWER_A, Set.of(OrganizationRole.REVIEWER)),
                new OrganizationMembership(ORG_B, REVIEWER_A, Set.of(OrganizationRole.REVIEWER)));
        AuthorizationGrant grant = new AuthorizationGrant(UUID.randomUUID(),
                SpeechActorRef.player(PUBLIC_EDITOR),
                new SpeechAuthorizationScope(SpeechScope.publicScope()),
                Set.of(SpeechPermission.PRONUNCIATION_EDIT), NOW, Optional.of(NOW.plusSeconds(5)));
        List<SpeechCatalogEntry> catalog = List.of(
                catalogEntry("org.company_a:cat.preview", PREVIEW_HASH, SpeechAssetStatus.APPROVED, Optional.empty()),
                catalogEntry("org.company_a:cat.one", "1".repeat(64), SpeechAssetStatus.APPROVED, Optional.empty()),
                catalogEntry("org.company_a:cat.two", "2".repeat(64), SpeechAssetStatus.APPROVED, Optional.empty()),
                catalogEntry("public:cat.one", "3".repeat(64), SpeechAssetStatus.APPROVED, Optional.empty()),
                catalogEntry("public:cat.two", "4".repeat(64), SpeechAssetStatus.APPROVED, Optional.empty()),
                catalogEntry("org.company_b:cat.secret", "5".repeat(64), SpeechAssetStatus.APPROVED, Optional.empty()));
        List<PronunciationEntry> pronunciations = List.of(
                new PronunciationEntry("org.company_a:obs", Locale.JAPAN, "表示", "ひょうじ",
                        PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of(), 1, ReviewStatus.UNREVIEWED),
                new PronunciationEntry("org.company_b:secret", Locale.JAPAN, "秘密", "ひみつ",
                        PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of(), 1, ReviewStatus.NEEDS_REVIEW));
        return new ManagementStateContent(organizations, memberships, List.of(grant), List.of(),
                new SpeechCatalogSnapshot(1, 1, 1, NOW, catalog),
                new PronunciationDictionarySnapshot(1, 1, NOW, pronunciations));
    }

    private static SpeechCatalogEntry catalogEntry(String semanticId, String hash, SpeechAssetStatus status,
                                                   Optional<io.github.liquidcatmofu.abs.speech.SpeechReviewProvenance> provenance) {
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                semanticId, 1, 1);
        return new SpeechCatalogEntry(key, "abs-speech:sha256:" + hash, hash,
                SpeechGranularity.PHRASE, status, SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.of(ManualProductionStatus.IMPORTED), NOW.minusSeconds(60), Map.of("provider", "p"), provenance);
    }

    private String catalogId(String semanticId) {
        return SpeechCatalog.snapshot().entries().stream()
                .filter(entry -> entry.key().semanticId().equals(semanticId))
                .findFirst().orElseThrow().persistenceId();
    }

    private MemoryHttpExchange request(UUID player, String method, String path, String body) {
        MemoryHttpExchange exchange = new MemoryHttpExchange(method, URI.create("/api/speech" + path),
                body.getBytes(StandardCharsets.UTF_8));
        exchange.getRequestHeaders().set("Cookie", WebAuthHelper.sessionCookieHeader(sessions.get(player)));
        exchange.getRequestHeaders().set("Content-Type", "application/json");
        if (!"GET".equals(method)) exchange.getRequestHeaders().set(WebAuthHelper.CSRF_HEADER, "1");
        return exchange;
    }

    private int status(SpeechAdminApiHandler handler, UUID player, String method, String path, String body)
            throws Exception {
        MemoryHttpExchange exchange = request(player, method, path, body);
        handler.handle(exchange);
        return exchange.getResponseCode();
    }

    private static String response(MemoryHttpExchange exchange) {
        return new String(exchange.responseBytes(), StandardCharsets.UTF_8);
    }

    private static Set<String> semanticIds(JsonObject response) {
        Set<String> values = new java.util.TreeSet<>();
        response.getAsJsonArray("entries").forEach(item ->
                values.add(item.getAsJsonObject().get("semanticId").getAsString()));
        return values;
    }

    private static final class TestClock extends Clock {
        private volatile Instant now;
        TestClock(Instant now) { this.now = now; }
        void set(Instant value) { this.now = value; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private static final class CountingAuthorization implements SpeechAuthorizationService {
        private final PermissionsAuthorizationService delegate = new PermissionsAuthorizationService();
        private int issued;
        @Override public SpeechAccessHandle issueHandle(SpeechActorRef actor,
                io.github.liquidcatmofu.abs.authorization.AuthorizationScope scope, Instant now) {
            issued++;
            return delegate.issueHandle(actor, scope, now);
        }
        @Override public SpeechAccessHandle issueOperatorHandle(SpeechActorRef actor,
                io.github.liquidcatmofu.abs.authorization.AuthorizationScope scope, Instant now) {
            issued++;
            return delegate.issueOperatorHandle(actor, scope, now);
        }
        @Override public SpeechAuthorizationDecision check(SpeechAccessHandle access,
                SpeechPermission permission, Instant now) {
            return delegate.check(access, permission, now);
        }
        @Override public SpeechAuthorizationDecision evaluate(ManagementStateSnapshot snapshot,
                io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationRequest request) {
            return delegate.evaluate(snapshot, request);
        }
        @Override public SpeechAuthorizationDecision checkUnowned(SpeechActorRef actor, boolean operator,
                SpeechPermission permission, Instant now) {
            return delegate.checkUnowned(actor, operator, permission, now);
        }
        @Override public SpeechActorRef actor(SpeechAccessHandle access, Instant now) {
            return delegate.actor(access, now);
        }
        @Override public io.github.liquidcatmofu.abs.authorization.AuthorizationScope scope(
                SpeechAccessHandle access, Instant now) {
            return delegate.scope(access, now);
        }
        @Override public boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy,
                io.github.liquidcatmofu.abs.authorization.AuthorizationScope requestScope, Instant now) {
            return delegate.canCancel(access, submittedBy, requestScope, now);
        }
    }
}
