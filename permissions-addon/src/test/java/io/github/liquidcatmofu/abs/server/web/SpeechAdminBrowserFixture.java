package io.github.liquidcatmofu.abs.server.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.liquidcatmofu.abs.authorization.AuthorizationGrant;
import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.DefaultSpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.ManagementStateContent;
import io.github.liquidcatmofu.abs.authorization.OrganizationArchiveConfirmations;
import io.github.liquidcatmofu.abs.authorization.OrganizationManagementService;
import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationMembership;
import io.github.liquidcatmofu.abs.authorization.OrganizationRole;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.ScopedSemanticId;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.SpeechScope;
import io.github.liquidcatmofu.abs.permissions.PermissionsTestSupport;
import io.github.liquidcatmofu.abs.speech.ManualProductionStatus;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionary;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.PronunciationEntry;
import io.github.liquidcatmofu.abs.speech.PronunciationStrategy;
import io.github.liquidcatmofu.abs.speech.ReviewStatus;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKey;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKeyCanonicalizer;
import io.github.liquidcatmofu.abs.speech.SpeechAssetOrigin;
import io.github.liquidcatmofu.abs.speech.SpeechAssetStatus;
import io.github.liquidcatmofu.abs.speech.SpeechCatalog;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogEntry;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechGranularity;
import io.github.liquidcatmofu.abs.speech.SpeechMutationGuard;
import io.github.liquidcatmofu.abs.speech.VoiceProfileId;
import io.github.liquidcatmofu.abs.server.SpeechAudioAssetStore;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Test-only loopback server used by {@code e2e/speech-admin-browser.mjs}. It combines the real
 * {@link SpeechAdminApiHandler} and management-state services with static fixture data for the
 * existing Library/TTS screens. Nothing here is packaged into production artifacts.
 */
public final class SpeechAdminBrowserFixture {
    private static final Gson GSON = new GsonBuilder().create();
    private static final Instant NOW = Instant.parse("2026-08-10T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final OrganizationId ORG_A = new OrganizationId("company_a");
    private static final OrganizationId ORG_B = new OrganizationId("company_b");
    private static final OrganizationId ORG_EMPTY = new OrganizationId("company_empty");
    private static final OrganizationId ORG_ARCH = new OrganizationId("company_arch");
    private static final SpeechActorRef SYSTEM = new SpeechActorRef(
            SpeechActorType.SYSTEM, "abs", "browser-fixture");

    private record Player(String key, UUID uuid, String name, boolean op) {}

    private record RequestRecord(String method, String path, String query, int status) {}

    private final Map<String, Player> players = new LinkedHashMap<>();
    private final Map<UUID, Player> playersByUuid = new ConcurrentHashMap<>();
    private final Map<String, UUID> sessionTokens = new ConcurrentHashMap<>();
    private final List<RequestRecord> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Long> delayedCatalogScopes = new ConcurrentHashMap<>();
    private final AtomicReference<Long> delayedAccessMillis = new AtomicReference<>();
    private final AtomicReference<Integer> failedAccessStatus = new AtomicReference<>();
    private final AtomicReference<Long> delayedPronunciationSaveMillis = new AtomicReference<>();
    private final AtomicReference<Long> delayedPreviewMillis = new AtomicReference<>();
    private final AtomicReference<Long> delayedHistoryMillis = new AtomicReference<>();
    private final AtomicBoolean shutdown = new AtomicBoolean();
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final AtomicReference<Instant> orgNow = new AtomicReference<>(NOW);
    private final Clock orgClock = new Clock() {
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return orgNow.get(); }
    };
    private final SpeechAdminApiHandler speechHandler;
    private final OrganizationAdminApiHandler organizationHandler;
    private final HttpServer server;
    private final ExecutorService executor;
    private final byte[] audioA;
    private final byte[] audioB;
    private final String hashA;
    private final String hashB;

    private SpeechAdminBrowserFixture() throws Exception {
        Path world = Files.createTempDirectory("abs-speech-browser-");
        Path fixtures = Path.of("e2e", "fixtures", "audio");
        audioA = Files.readAllBytes(fixtures.resolve("short.ogg"));
        audioB = Files.readAllBytes(fixtures.resolve("alternate.ogg"));

        registerPlayer("viewer", "00000000-0000-0000-0000-000000000501", "Viewer", false);
        registerPlayer("editor", "00000000-0000-0000-0000-000000000502", "Editor", false);
        registerPlayer("reviewer", "00000000-0000-0000-0000-000000000503", "Reviewer", false);
        registerPlayer("combined", "00000000-0000-0000-0000-000000000504", "Combined", false);
        registerPlayer("manager", "00000000-0000-0000-0000-000000000505", "Manager", false);
        registerPlayer("op", "00000000-0000-0000-0000-000000000506", "Operator", true);
        registerPlayer("editor_b", "00000000-0000-0000-0000-000000000507", "EditorB", false);
        registerPlayer("reviewer_b", "00000000-0000-0000-0000-000000000508", "ReviewerB", false);
        registerPlayer("editor_empty", "00000000-0000-0000-0000-000000000509", "EditorEmpty", false);
        registerPlayer("reviewer_empty", "00000000-0000-0000-0000-000000000510", "ReviewerEmpty", false);
        registerPlayer("reviewer_arch", "00000000-0000-0000-0000-000000000511", "ReviewerArch", false);
        registerPlayer("public_editor", "00000000-0000-0000-0000-000000000512", "PublicEditor", false);
        registerPlayer("op2", "00000000-0000-0000-0000-000000000513", "OperatorTwo", true);

        ManagementState.resetForTests(CLOCK);
        SpeechCatalog.init(world);
        PronunciationDictionary.init(world);
        SpeechAudioAssetStore.init(world);
        hashA = SpeechAudioAssetStore.register(audioA).contentHash();
        hashB = SpeechAudioAssetStore.register(audioB).contentHash();
        ManagementState.transact(SYSTEM, GlobalAuthorizationScope.INSTANCE, "fixture.seed", "fixture",
                Map.of(), content -> seededContent(hashA, hashB));
        PermissionsTestSupport.installDetailed();

        java.util.function.Function<UUID, Optional<Boolean>> operatorLookup = uuid ->
                Optional.ofNullable(playersByUuid.get(uuid)).map(Player::op);
        speechHandler = new SpeechAdminApiHandler(operatorLookup, CLOCK);
        organizationHandler = new OrganizationAdminApiHandler(
                operatorLookup,
                uuid -> playersByUuid.containsKey(uuid) ? Optional.of(uuid) : Optional.empty(),
                orgClock,
                SpeechAuthorizationServiceRegistry.management().organizations(),
                ManagementState::snapshot,
                new OrganizationArchiveConfirmations());
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newFixedThreadPool(8, runnable -> {
            Thread thread = new Thread(runnable, "abs-speech-browser-fixture");
            thread.setDaemon(true);
            return thread;
        });
        server.createContext("/", this::dispatch);
        server.setExecutor(executor);
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdownNow));
    }

    public static void main(String[] args) throws Exception {
        SpeechAdminBrowserFixture fixture = new SpeechAdminBrowserFixture();
        System.out.println("FIXTURE_READY port=" + fixture.server.getAddress().getPort());
        System.out.flush();
        fixture.stopped.await();
    }

    private void registerPlayer(String key, String uuid, String name, boolean op) {
        Player player = new Player(key, UUID.fromString(uuid), name, op);
        players.put(key, player);
        playersByUuid.put(player.uuid(), player);
    }

    private ManagementStateContent seededContent(String hashA, String hashB) {
        List<Organization> organizations = List.of(
                new Organization(ORG_A, "Company A", OrganizationStatus.ACTIVE),
                new Organization(ORG_B, "Company B", OrganizationStatus.ACTIVE),
                new Organization(ORG_EMPTY, "Empty Company", OrganizationStatus.ACTIVE),
                new Organization(ORG_ARCH, "Archived Company", OrganizationStatus.ARCHIVED));
        List<OrganizationMembership> memberships = List.of(
                membership(ORG_A, "viewer", OrganizationRole.VIEWER),
                membership(ORG_A, "editor", OrganizationRole.EDITOR),
                membership(ORG_A, "reviewer", OrganizationRole.REVIEWER),
                new OrganizationMembership(ORG_A, playerUuid("combined"),
                        Set.of(OrganizationRole.EDITOR, OrganizationRole.REVIEWER)),
                membership(ORG_A, "manager", OrganizationRole.MANAGER),
                membership(ORG_B, "editor_b", OrganizationRole.EDITOR),
                membership(ORG_B, "reviewer_b", OrganizationRole.REVIEWER),
                membership(ORG_EMPTY, "editor_empty", OrganizationRole.EDITOR),
                membership(ORG_EMPTY, "reviewer_empty", OrganizationRole.REVIEWER),
                membership(ORG_ARCH, "reviewer_arch", OrganizationRole.REVIEWER));
        List<AuthorizationGrant> grants = List.of(new AuthorizationGrant(UUID.randomUUID(),
                SpeechActorRef.player(playerUuid("public_editor")),
                new SpeechAuthorizationScope(SpeechScope.publicScope()),
                Set.of(SpeechPermission.PRONUNCIATION_EDIT, SpeechPermission.PRONUNCIATION_REVIEW),
                NOW.minusSeconds(60), Optional.of(NOW.plusSeconds(86400))));
        List<SpeechCatalogEntry> catalog = new ArrayList<>();
        catalog.add(catalogEntry("org.company_a:cat.approved", hashA, SpeechAssetStatus.APPROVED));
        catalog.add(catalogEntry("org.company_a:cat.needs", hashA, SpeechAssetStatus.NEEDS_REVIEW));
        catalog.add(catalogEntry("org.company_b:cat.approved", hashB, SpeechAssetStatus.APPROVED));
        catalog.add(catalogEntry("org.company_b:cat.needs", hashB, SpeechAssetStatus.NEEDS_REVIEW));
        catalog.add(catalogEntry("public:cat.approved", hashA, SpeechAssetStatus.APPROVED));
        catalog.add(catalogEntry("public:cat.needs", hashA, SpeechAssetStatus.NEEDS_REVIEW));
        catalog.add(catalogEntry("org.company_arch:cat.approved", hashA, SpeechAssetStatus.APPROVED));
        catalog.add(catalogEntry("org.company_arch:cat.needs", hashA, SpeechAssetStatus.NEEDS_REVIEW));
        List<PronunciationEntry> pronunciations = List.of(
                pronunciation("org.company_a:pron.approved", "日本橋", "にほんばし", 1, ReviewStatus.APPROVED),
                pronunciation("org.company_a:pron.needs", "日本橋", "にっぽんばし", 1, ReviewStatus.NEEDS_REVIEW),
                pronunciation("org.company_a:pron.draft", "日本橋", "にほんばし下書き", 1, ReviewStatus.UNREVIEWED),
                pronunciation("org.company_b:pron.draft", "日本橋", "B下書き", 1, ReviewStatus.UNREVIEWED),
                pronunciation("public:pron.approved", "駅", "えき", 1, ReviewStatus.APPROVED),
                pronunciation("public:pron.draft", "駅", "えき下書き", 1, ReviewStatus.UNREVIEWED),
                pronunciation("org.company_arch:pron.approved", "旧線", "きゅうせん", 1, ReviewStatus.APPROVED));
        return new ManagementStateContent(organizations, memberships, grants, List.of(),
                new SpeechCatalogSnapshot(1, 1, 1, NOW, catalog),
                new PronunciationDictionarySnapshot(1, 1, NOW, pronunciations));
    }

    private OrganizationMembership membership(OrganizationId org, String player, OrganizationRole role) {
        return new OrganizationMembership(org, playerUuid(player), Set.of(role));
    }

    private UUID playerUuid(String key) {
        return players.get(key).uuid();
    }

    private static SpeechCatalogEntry catalogEntry(String semanticId, String hash, SpeechAssetStatus status) {
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                semanticId, 1, 1);
        return new SpeechCatalogEntry(key, "abs-speech:sha256:" + hash, hash,
                SpeechGranularity.PHRASE, status, SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.of(ManualProductionStatus.IMPORTED), NOW.minusSeconds(120),
                Map.of("provider", "fixtureProvider"));
    }

    private static PronunciationEntry pronunciation(String semanticId, String displayText, String reading,
                                                    int revision, ReviewStatus status) {
        return new PronunciationEntry(semanticId, Locale.JAPAN, displayText, reading,
                PronunciationStrategy.PHRASE_DICTIONARY, "fixture", Map.of("accent", 1),
                revision, status);
    }

    private void dispatch(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            if (path.startsWith("/__fixture/")) {
                handleFixture(exchange, path);
                return;
            }
            if (path.equals("/") || path.equals("/ui") || path.startsWith("/ui/")) {
                if (path.equals("/") || path.equals("/ui")) {
                    exchange.getResponseHeaders().set("Location", "/ui/");
                    exchange.sendResponseHeaders(302, -1);
                    return;
                }
                new WebUIHandler().handle(exchange);
                return;
            }
            if (path.equals("/api/speech") || path.startsWith("/api/speech/")) {
                String scope = queryParameter(exchange, "scope");
                String method = exchange.getRequestMethod();
                if ("GET".equals(method) && path.equals("/api/speech/catalog") && scope != null) {
                    sleepFor(delayedCatalogScopes.remove(scope));
                }
                if ("GET".equals(method) && path.equals("/api/speech/access")) {
                    sleepFor(delayedAccessMillis.getAndSet(null));
                    Integer failure = failedAccessStatus.getAndSet(null);
                    if (failure != null) {
                        WebAuthHelper.sendError(exchange, failure, "fixture access failure");
                        requests.add(new RequestRecord(method, path, "", failure));
                        return;
                    }
                }
                if (("PATCH".equals(method) || "POST".equals(method))
                        && path.equals("/api/speech/pronunciations")) {
                    sleepFor(delayedPronunciationSaveMillis.getAndSet(null));
                }
                if ("GET".equals(method) && path.endsWith("/preview")) {
                    sleepFor(delayedPreviewMillis.getAndSet(null));
                }
                if ("GET".equals(method) && path.endsWith("/history")) {
                    sleepFor(delayedHistoryMillis.getAndSet(null));
                }
                int status = 500;
                try {
                    speechHandler.handle(exchange);
                    status = exchange.getResponseCode();
                } finally {
                    requests.add(new RequestRecord(method, path, scope == null ? "" : scope, status));
                }
                return;
            }
            if (path.equals("/api/organizations") || path.startsWith("/api/organizations/")) {
                String method = exchange.getRequestMethod();
                int status = 500;
                try {
                    organizationHandler.handle(exchange);
                    status = exchange.getResponseCode();
                } finally {
                    requests.add(new RequestRecord(method, path, "", status));
                }
                return;
            }
            if (path.equals("/api/me")) {
                handleMe(exchange);
                return;
            }
            if (path.startsWith("/api/library") || path.equals("/api/tts")
                    || path.startsWith("/api/blocks")) {
                handleStaticFixtureApi(exchange, path);
                return;
            }
            WebAuthHelper.sendError(exchange, 404, "Not Found");
        } finally {
            exchange.close();
        }
    }

    private void handleFixture(HttpExchange exchange, String path) throws IOException {
        if (path.equals("/__fixture/login")) {
            String key = queryParameter(exchange, "player");
            Player player = players.get(key);
            if (player == null) {
                WebAuthHelper.sendError(exchange, 404, "Unknown fixture player");
                return;
            }
            UUID token = WebSessionStore.createSession(player.uuid());
            sessionTokens.put(key, token);
            exchange.getResponseHeaders().set("Set-Cookie",
                    WebAuthHelper.sessionCookieHeader(token) + "; HttpOnly; Path=/; SameSite=Lax");
            exchange.getResponseHeaders().set("Location", "/ui/");
            exchange.sendResponseHeaders(302, -1);
            return;
        }
        if (path.equals("/__fixture/requests")) {
            JsonArray array = new JsonArray();
            for (RequestRecord request : requests) {
                JsonObject json = new JsonObject();
                json.addProperty("method", request.method());
                json.addProperty("path", request.path());
                json.addProperty("scope", request.query());
                json.addProperty("status", request.status());
                array.add(json);
            }
            JsonObject response = new JsonObject();
            response.add("requests", array);
            WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
            return;
        }
        if (path.equals("/__fixture/action")) {
            String name = queryParameter(exchange, "name");
            JsonObject response = new JsonObject();
            response.addProperty("ok", true);
            if ("clearRequests".equals(name)) {
                requests.clear();
            } else if ("revokeMembership".equals(name)) {
                revokeMembership(queryParameter(exchange, "org"), queryParameter(exchange, "player"));
            } else if ("invalidateSession".equals(name)) {
                Player player = players.get(queryParameter(exchange, "player"));
                if (player == null) throw new IllegalArgumentException("player is required");
                UUID token = sessionTokens.remove(player.key());
                WebSessionStore.invalidate(token);
            } else if ("replaceCatalog".equals(name)) {
                replaceCatalog(queryParameter(exchange, "semanticId"),
                        Integer.parseInt(queryParameter(exchange, "audio")));
            } else if ("catalogKeyId".equals(name)) {
                String semanticId = queryParameter(exchange, "semanticId");
                SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                        semanticId, 1, 1);
                response.addProperty("keyId", SpeechAssetKeyCanonicalizer.persistenceId(key));
            } else if ("editPronunciation".equals(name)) {
                editPronunciation(queryParameter(exchange, "semanticId"),
                        queryParameter(exchange, "locale"),
                        queryParameter(exchange, "displayText"),
                        queryParameter(exchange, "reading"));
            } else if ("delayCatalog".equals(name)) {
                String scope = queryParameter(exchange, "scope");
                long millis = Long.parseLong(queryParameter(exchange, "ms"));
                delayedCatalogScopes.put(scope, millis);
            } else if ("delayAccess".equals(name)) {
                delayedAccessMillis.set(Long.parseLong(queryParameter(exchange, "ms")));
            } else if ("failAccess".equals(name)) {
                failedAccessStatus.set(Integer.parseInt(queryParameter(exchange, "status")));
            } else if ("delayPronunciationSave".equals(name)) {
                delayedPronunciationSaveMillis.set(Long.parseLong(queryParameter(exchange, "ms")));
            } else if ("delayPreview".equals(name)) {
                delayedPreviewMillis.set(Long.parseLong(queryParameter(exchange, "ms")));
            } else if ("delayHistory".equals(name)) {
                delayedHistoryMillis.set(Long.parseLong(queryParameter(exchange, "ms")));
            } else if ("advanceOrgClock".equals(name)) {
                orgNow.set(orgNow.get().plusSeconds(Long.parseLong(queryParameter(exchange, "seconds"))));
            } else if ("setOp".equals(name)) {
                String key = queryParameter(exchange, "player");
                Player player = players.get(key);
                if (player == null) throw new IllegalArgumentException("player is required");
                boolean value = Boolean.parseBoolean(queryParameter(exchange, "value"));
                Player updated = new Player(player.key(), player.uuid(), player.name(), value);
                players.put(key, updated);
                playersByUuid.put(updated.uuid(), updated);
            } else if ("setMembership".equals(name)) {
                String org = queryParameter(exchange, "org");
                String playerKey = queryParameter(exchange, "player");
                if (org == null || playerKey == null) throw new IllegalArgumentException("org and player required");
                java.util.Set<OrganizationRole> roles = java.util.Arrays.stream(
                                queryParameter(exchange, "roles").split(","))
                        .filter(value -> !value.isBlank())
                        .map(value -> OrganizationRole.valueOf(value.strip()))
                        .collect(java.util.stream.Collectors.toCollection(
                                () -> java.util.EnumSet.noneOf(OrganizationRole.class)));
                SpeechAuthorizationServiceRegistry.management().organizations()
                        .setMembership(SpeechActorRef.player(playerUuid("op")), true,
                                new OrganizationId(org), playerUuid(playerKey), roles, orgNow.get());
            } else if ("shutdown".equals(name)) {
                response.addProperty("stopping", true);
                WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
                Thread stopper = new Thread(() -> {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    shutdownNow();
                }, "abs-speech-browser-stop");
                stopper.setDaemon(true);
                stopper.start();
                return;
            } else {
                throw new IllegalArgumentException("unknown fixture action: " + name);
            }
            WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
            return;
        }
        WebAuthHelper.sendError(exchange, 404, "Not Found");
    }

    private void revokeMembership(String orgValue, String playerKey) throws IOException {
        if (orgValue == null || playerKey == null) throw new IllegalArgumentException("org and player required");
        OrganizationId org = new OrganizationId(orgValue);
        UUID player = playerUuid(playerKey);
        ManagementState.transact(SYSTEM, GlobalAuthorizationScope.INSTANCE, "fixture.revokeMembership",
                org.value(), Map.of("player", playerKey), content -> {
                    List<OrganizationMembership> memberships = content.memberships().stream()
                            .filter(m -> !(m.organizationId().equals(org) && m.playerId().equals(player)))
                            .toList();
                    return new ManagementStateContent(content.organizations(), memberships,
                            content.grants(), content.ownershipTransfers(), content.catalog(),
                            content.pronunciationDictionary());
                });
    }

    private void replaceCatalog(String semanticId, int audio) throws IOException {
        if (semanticId == null) throw new IllegalArgumentException("semanticId required");
        String hash = audio == 2 ? hashB : hashA;
        SpeechScope scope = ScopedSemanticId.parse(semanticId).scope();
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                semanticId, 1, 1);
        SpeechCatalogEntry replacement = new SpeechCatalogEntry(key,
                "abs-speech:sha256:" + hash, hash, SpeechGranularity.PHRASE,
                SpeechAssetStatus.NEEDS_REVIEW, SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.of(ManualProductionStatus.IMPORTED), NOW.minusSeconds(120),
                Map.of("provider", "fixtureProvider"));
        SpeechCatalog.register(replacement, SpeechActorRef.player(playerUuid("op")), true,
                Optional.of(scope), Optional.empty(), Optional.empty(), NOW);
    }

    private void editPronunciation(String semanticId, String locale, String displayText, String reading)
            throws IOException {
        if (semanticId == null || locale == null || displayText == null) {
            throw new IllegalArgumentException("semanticId, locale and displayText required");
        }
        SpeechActorRef operator = SpeechActorRef.player(playerUuid("op"));
        PronunciationDictionary.patch(semanticId, Locale.forLanguageTag(locale),
                Optional.of(displayText), Optional.of(reading == null ? "" : reading),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                operator, SpeechMutationGuard.fixed(operator, true, NOW), Optional.empty(),
                Optional.empty(), false, Optional.empty(), Optional.empty());
    }

    private void shutdownNow() {
        if (!shutdown.compareAndSet(false, true)) return;
        server.stop(0);
        executor.shutdownNow();
        try {
            executor.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        stopped.countDown();
    }

    private Player authenticatedPlayer(HttpExchange exchange) {
        UUID token = WebAuthHelper.extractSessionToken(exchange).orElse(null);
        if (token == null) return null;
        UUID uuid = WebSessionStore.getPlayerUuid(token).orElse(null);
        return uuid == null ? null : playersByUuid.get(uuid);
    }

    private void handleMe(HttpExchange exchange) throws IOException {
        Player player = authenticatedPlayer(exchange);
        if (player == null) {
            WebAuthHelper.sendError(exchange, 401, "Unauthorized");
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty("uuid", player.uuid().toString());
        json.addProperty("name", player.name());
        json.addProperty("isOp", player.op());
        json.addProperty("authorizationMode", "DETAILED");
        json.addProperty("detailedAuthorization", true);
        json.addProperty("organizationManagement", true);
        json.addProperty("publicGrants", true);
        json.addProperty("ownershipTransfer", true);
        json.addProperty("libraryAcl", true);
        json.addProperty("reviewWorkflow", true);
        json.addProperty("allowEditOthers", false);
        json.addProperty("providerId", "abs_permissions");
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(json));
    }

    private void handleStaticFixtureApi(HttpExchange exchange, String path) throws IOException {
        Player player = authenticatedPlayer(exchange);
        if (player == null) {
            WebAuthHelper.sendError(exchange, 401, "Unauthorized");
            return;
        }
        if (!"GET".equals(exchange.getRequestMethod())) {
            WebAuthHelper.sendError(exchange, 405, "Method Not Allowed");
            return;
        }
        if (path.equals("/api/tts")) {
            String json = "{\"installed\":true,\"available\":true,\"engines\":[{"
                    + "\"id\":\"voicevox\",\"name\":\"VOICEVOX\","
                    + "\"speakers\":[{\"id\":\"1\",\"name\":\"ずんだもん\"}],"
                    + "\"params\":[{\"key\":\"speedScale\",\"label\":\"速度\","
                    + "\"min\":0.5,\"max\":2.0,\"step\":0.05,\"def\":1.0}]}]}";
            WebAuthHelper.sendJson(exchange, 200, json);
            return;
        }
        if (path.equals("/api/library")) {
            JsonObject folder = new JsonObject();
            folder.addProperty("id", "root");
            folder.addProperty("displayName", "マイライブラリ");
            folder.addProperty("ownerUuid", player.uuid().toString());
            folder.addProperty("ownerName", player.name());
            folder.addProperty("parentId", (String) null);
            folder.addProperty("root", true);
            folder.addProperty("revision", 1);
            folder.addProperty("accessClass", "OWNER");
            JsonArray permissions = new JsonArray();
            for (String permission : List.of("READ", "WRITE", "CONFIGURE")) permissions.add(permission);
            folder.add("permissions", permissions);
            folder.add("organization", new JsonArray());
            folder.add("others", new JsonArray());
            JsonArray list = new JsonArray();
            list.add(folder);
            WebAuthHelper.sendJson(exchange, 200, GSON.toJson(list));
            return;
        }
        if (path.startsWith("/api/library/root/audio")) {
            JsonObject audio = new JsonObject();
            audio.addProperty("id", "a1");
            audio.addProperty("displayName", "静的サンプル");
            audio.addProperty("durationTicks", 20);
            JsonArray list = new JsonArray();
            list.add(audio);
            WebAuthHelper.sendJson(exchange, 200, GSON.toJson(list));
            return;
        }
        if (path.startsWith("/api/library/root/tts")) {
            JsonObject tts = new JsonObject();
            tts.addProperty("id", "t1");
            tts.addProperty("displayName", "既存TTS");
            tts.addProperty("engineId", "voicevox");
            tts.addProperty("speakerId", "1");
            tts.addProperty("speakerName", "ずんだもん");
            tts.addProperty("text", "既存のセリフ");
            tts.addProperty("durationTicks", 20);
            JsonArray list = new JsonArray();
            list.add(tts);
            WebAuthHelper.sendJson(exchange, 200, GSON.toJson(list));
            return;
        }
        if (path.startsWith("/api/library/root/sequences") || path.startsWith("/api/blocks")) {
            WebAuthHelper.sendJson(exchange, 200, "[]");
            return;
        }
        WebAuthHelper.sendError(exchange, 404, "Not Found");
    }

    private static void sleepFor(Long delay) {
        if (delay == null || delay <= 0) return;
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String queryParameter(HttpExchange exchange, String key) {
        String query = exchange.getRequestURI().getRawQuery();
        if (query == null || query.isBlank()) return null;
        for (String pair : query.split("&")) {
            String[] kv = pair.split("=", 2);
            String name = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
            if (!name.equals(key)) continue;
            return kv.length == 2 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "";
        }
        return null;
    }
}
