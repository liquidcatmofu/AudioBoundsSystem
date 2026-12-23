package io.github.liquidcatmofu.abs.server.web;

import io.github.liquidcatmofu.abs.permissions.PermissionsTestSupport;

import com.google.gson.JsonParser;
import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.server.SpeechAudioAssetStore;
import io.github.liquidcatmofu.abs.speech.ManualProductionStatus;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionary;
import io.github.liquidcatmofu.abs.speech.ReviewStatus;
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

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SpeechAdminApiHandlerTest {
    @TempDir
    Path worldRoot;

    private UUID playerUuid;
    private UUID session;
    private SpeechAdminApiHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        WebSessionStore.clear();
        SpeechCatalog.init(worldRoot);
        PronunciationDictionary.init(worldRoot);
        SpeechAudioAssetStore.init(worldRoot);
        PermissionsTestSupport.installDetailed();
        playerUuid = UUID.randomUUID();
        session = WebSessionStore.createSession(playerUuid);
        handler = new SpeechAdminApiHandler(playerUuid::equals);
    }

    @AfterEach
    void tearDown() {
        WebSessionStore.clear();
        PermissionsTestSupport.clearRegistry();
    }

    @Test
    void operatorCanListAndApproveCatalogEntry() throws Exception {
        byte[] previewBytes = new byte[] {'O', 'g', 'g', 'S', 1, 2, 3};
        String hash = AudioContent.sha256(previewBytes);
        SpeechCatalogEntry entry = catalogEntry(hash);
        SpeechCatalog.commit(List.of(entry));
        Files.write(SpeechAudioAssetStore.getDirectory().resolve(entry.contentHash() + ".ogg"), previewBytes);

        MemoryHttpExchange list = exchange("GET", "/api/speech/catalog", "");
        handler.handle(list);
        assertEquals(200, list.getResponseCode());
        assertEquals(entry.persistenceId(), JsonParser.parseString(response(list)).getAsJsonObject()
                .getAsJsonArray("entries").get(0).getAsJsonObject().get("keyId").getAsString());

        MemoryHttpExchange preview = exchange("GET",
                "/api/speech/catalog/" + entry.persistenceId() + "/preview", "");
        handler.handle(preview);
        assertEquals(200, preview.getResponseCode());
        assertEquals("audio/ogg", preview.getResponseHeaders().getFirst("Content-Type"));
        assertEquals(previewBytes.length, preview.responseBytes().length);

        MemoryHttpExchange approve = exchange("PATCH", "/api/speech/catalog/" + entry.persistenceId(),
                "{\"status\":\"APPROVED\",\"expectedGeneration\":\"" + SpeechCatalog.reviewGeneration(entry, io.github.liquidcatmofu.abs.authorization.ManagementState.snapshot().auditEvents()) + "\"}");
        approve.getRequestHeaders().set(WebAuthHelper.CSRF_HEADER, "1");
        handler.handle(approve);

        assertEquals(200, approve.getResponseCode());
        assertEquals(SpeechAssetStatus.APPROVED,
                SpeechCatalog.snapshot().find(entry.key()).orElseThrow().status());
    }

    @Test
    void operatorCreatesSubmitsAndReviewsPronunciationEntrySeparately() throws Exception {
        String body = "{\"semanticId\":\"public:station:1\",\"locale\":\"ja-JP\","
                + "\"displayText\":\"日本橋\",\"reading\":\"にほんばし\","
                + "\"strategy\":\"PHRASE_DICTIONARY\",\"providerNotation\":\"\","
                + "\"providerOverrides\":{\"accent\":1},\"revision\":1,"
                + "\"reviewStatus\":\"UNREVIEWED\"}";
        MemoryHttpExchange create = exchange("POST", "/api/speech/pronunciations", body);
        create.getRequestHeaders().set(WebAuthHelper.CSRF_HEADER, "1");
        handler.handle(create);
        assertEquals(200, create.getResponseCode());
        assertEquals(ReviewStatus.UNREVIEWED, PronunciationDictionary.snapshot()
                .find("public:station:1", Locale.JAPAN).orElseThrow().reviewStatus());

        MemoryHttpExchange submit = exchange("POST", "/api/speech/pronunciations/submit",
                "{\"semanticId\":\"public:station:1\",\"locale\":\"ja-JP\"}");
        submit.getRequestHeaders().set(WebAuthHelper.CSRF_HEADER, "1");
        handler.handle(submit);
        assertEquals(200, submit.getResponseCode());
        assertEquals(ReviewStatus.NEEDS_REVIEW, PronunciationDictionary.snapshot()
                .find("public:station:1", Locale.JAPAN).orElseThrow().reviewStatus());

        MemoryHttpExchange review = exchange("POST", "/api/speech/pronunciations/review",
                "{\"semanticId\":\"public:station:1\",\"locale\":\"ja-JP\",\"action\":\"APPROVE\",\"expectedRevision\":1}");
        review.getRequestHeaders().set(WebAuthHelper.CSRF_HEADER, "1");
        handler.handle(review);
        assertEquals(200, review.getResponseCode());
        assertEquals(ReviewStatus.APPROVED, PronunciationDictionary.snapshot()
                .find("public:station:1", Locale.JAPAN).orElseThrow().reviewStatus());
    }

    @Test
    void rejectsNonOperatorAndMutationWithoutCsrf() throws Exception {
        SpeechAdminApiHandler deniedHandler = new SpeechAdminApiHandler(ignored -> false);
        MemoryHttpExchange denied = exchange("GET", "/api/speech/catalog", "");
        deniedHandler.handle(denied);
        assertEquals(200, denied.getResponseCode());

        MemoryHttpExchange noCsrf = exchange("POST", "/api/speech/pronunciations", "{}");
        handler.handle(noCsrf);
        assertEquals(403, noCsrf.getResponseCode());
    }

    @Test
    void malformedPronunciationBodyReturnsClientError() throws Exception {
        MemoryHttpExchange malformed = exchange("POST", "/api/speech/pronunciations", "{not-json");
        malformed.getRequestHeaders().set(WebAuthHelper.CSRF_HEADER, "1");

        handler.handle(malformed);

        assertEquals(400, malformed.getResponseCode());
    }

    private MemoryHttpExchange exchange(String method, String path, String body) {
        MemoryHttpExchange exchange = new MemoryHttpExchange(method, URI.create(path),
                body.getBytes(StandardCharsets.UTF_8));
        exchange.getRequestHeaders().set("Cookie", WebAuthHelper.sessionCookieHeader(session));
        exchange.getRequestHeaders().set("Content-Type", "application/json");
        return exchange;
    }

    private static String response(MemoryHttpExchange exchange) {
        return new String(exchange.responseBytes(), StandardCharsets.UTF_8);
    }

    private static SpeechCatalogEntry catalogEntry(String hash) {
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                "public:station:1", 1, 1);
        return new SpeechCatalogEntry(key, "abs-speech:sha256:" + hash, hash,
                SpeechGranularity.PHRASE, SpeechAssetStatus.NEEDS_REVIEW,
                SpeechAssetOrigin.MANUAL_IMPORT, Optional.of(ManualProductionStatus.IMPORTED),
                Instant.parse("2026-08-04T00:00:00Z"), Map.of());
    }
}
