package io.github.liquidcatmofu.abs.server.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import io.github.liquidcatmofu.abs.server.SpeechAudioAssetStore;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKey;
import io.github.liquidcatmofu.abs.speech.SpeechAssetOrigin;
import io.github.liquidcatmofu.abs.speech.SpeechAssetStatus;
import io.github.liquidcatmofu.abs.speech.SpeechCatalog;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogEntry;
import io.github.liquidcatmofu.abs.speech.SpeechGranularity;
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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SpeechAdminStandardCatalogVisibilityTest {
    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UUID VIEWER = UUID.fromString("00000000-0000-0000-0000-000000000801");
    private static final byte[] AUDIO = new byte[] {'O', 'g', 'g', 'S', 2, 4, 6};
    private static final String HASH = AudioContent.sha256(AUDIO);

    @TempDir
    Path world;

    private final Map<String, String> catalogIds = new LinkedHashMap<>();
    private UUID session;
    private SpeechAdminApiHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        WebSessionStore.clear();
        SpeechAuthorizationServiceRegistry.get().ifPresent(SpeechAuthorizationServiceRegistry::clear);
        WorldOwnershipConfig.reset();
        ManagementState.resetForTests(CLOCK);
        SpeechCatalog.init(world);
        SpeechAudioAssetStore.init(world);
        Files.write(SpeechAudioAssetStore.getDirectory().resolve(HASH + ".ogg"), AUDIO);

        List<SpeechCatalogEntry> entries = new ArrayList<>();
        for (SpeechAssetStatus status : List.of(SpeechAssetStatus.AVAILABLE, SpeechAssetStatus.APPROVED,
                SpeechAssetStatus.NEEDS_REVIEW, SpeechAssetStatus.REJECTED, SpeechAssetStatus.STALE,
                SpeechAssetStatus.INVALID)) {
            String semanticId = "public:standard." + status.name().toLowerCase(Locale.ROOT);
            SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                    semanticId, 1, 1);
            SpeechCatalogEntry entry = new SpeechCatalogEntry(key, "abs-speech:sha256:" + HASH, HASH,
                    SpeechGranularity.PHRASE, status, SpeechAssetOrigin.MANUAL_IMPORT,
                    Optional.empty(), NOW, Map.of());
            entries.add(entry);
            catalogIds.put(semanticId, entry.persistenceId());
        }
        SpeechCatalog.commit(entries);

        session = WebSessionStore.createSession(VIEWER);
        handler = new SpeechAdminApiHandler((java.util.function.Predicate<UUID>) player -> false, CLOCK);
    }

    @AfterEach
    void tearDown() {
        WebSessionStore.clear();
        SpeechAuthorizationServiceRegistry.get().ifPresent(SpeechAuthorizationServiceRegistry::clear);
        WorldOwnershipConfig.reset();
        ManagementState.resetForTests(Clock.systemUTC());
    }

    @Test
    void standardModeShowsAndPreviewsOnlyUsableCatalogStatuses() throws Exception {
        MemoryHttpExchange list = request("GET", "/api/speech/catalog");
        handler.handle(list);
        assertEquals(200, list.getResponseCode());
        Set<String> visible = new java.util.TreeSet<>();
        JsonArray entries = JsonParser.parseString(response(list)).getAsJsonObject()
                .getAsJsonArray("entries");
        for (JsonElement item : entries) {
            visible.add(item.getAsJsonObject().get("semanticId").getAsString());
        }
        assertEquals(Set.of("public:standard.available", "public:standard.approved"), visible);

        for (var item : catalogIds.entrySet()) {
            String semanticId = item.getKey();
            String path = "/api/speech/catalog/" + item.getValue();
            boolean usable = semanticId.equals("public:standard.available")
                    || semanticId.equals("public:standard.approved");
            MemoryHttpExchange detail = request("GET", path);
            handler.handle(detail);
            assertEquals(usable ? 200 : 404, detail.getResponseCode(), "detail " + semanticId);
            MemoryHttpExchange preview = request("GET", path + "/preview");
            handler.handle(preview);
            assertEquals(usable ? 200 : 404, preview.getResponseCode(), "preview " + semanticId);
            if (usable) assertArrayEquals(AUDIO, preview.responseBytes());
        }
    }

    private MemoryHttpExchange request(String method, String path) throws IOException {
        return request(method, path, "");
    }

    private MemoryHttpExchange request(String method, String path, String body) {
        MemoryHttpExchange exchange = new MemoryHttpExchange(method, URI.create(path),
                body.getBytes(StandardCharsets.UTF_8));
        exchange.getRequestHeaders().set("Cookie", WebAuthHelper.sessionCookieHeader(session));
        exchange.getRequestHeaders().set("Content-Type", "application/json");
        if (!"GET".equals(method)) exchange.getRequestHeaders().set(WebAuthHelper.CSRF_HEADER, "1");
        return exchange;
    }

    private static String response(MemoryHttpExchange exchange) {
        return new String(exchange.responseBytes(), StandardCharsets.UTF_8);
    }
}
