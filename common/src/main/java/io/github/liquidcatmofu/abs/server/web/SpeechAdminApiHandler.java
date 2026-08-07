package io.github.liquidcatmofu.abs.server.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionary;
import io.github.liquidcatmofu.abs.speech.PronunciationEntry;
import io.github.liquidcatmofu.abs.speech.PronunciationStrategy;
import io.github.liquidcatmofu.abs.speech.ReviewStatus;
import io.github.liquidcatmofu.abs.speech.SpeechAssetStatus;
import io.github.liquidcatmofu.abs.speech.SpeechCatalog;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogEntry;
import io.github.liquidcatmofu.abs.speech.SpeechReviewProvenance;
import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.server.SpeechAudioAssetStore;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Operator-only Catalog and pronunciation review API. */
public final class SpeechAdminApiHandler implements HttpHandler {
    private static final Gson GSON = new GsonBuilder().create();
    private static final String ROOT = "/api/speech";
    private final Predicate<UUID> isOperator;

    public SpeechAdminApiHandler(MinecraftServer server) {
        this(playerUuid -> {
            var player = server.getPlayerList().getPlayer(playerUuid);
            return player != null && server.getPlayerList().isOp(player.getGameProfile());
        });
    }

    SpeechAdminApiHandler(Predicate<UUID> isOperator) {
        this.isOperator = isOperator;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        UUID playerUuid = WebAuthHelper.extractSessionToken(exchange)
                .flatMap(WebSessionStore::getPlayerUuid).orElse(null);
        if (playerUuid == null) {
            WebAuthHelper.sendError(exchange, 401, "Unauthorized");
            return;
        }
        if (!isOperator.test(playerUuid)) {
            WebAuthHelper.sendError(exchange, 403, "OP 権限が必要です");
            return;
        }
        if (!WebAuthHelper.validateMutationHeader(exchange)) return;

        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        try {
            if ("GET".equals(method) && path.equals(ROOT + "/catalog")) {
                sendCatalog(exchange);
            } else if ("GET".equals(method) && path.startsWith(ROOT + "/catalog/")
                    && path.endsWith("/preview")) {
                String keyId = path.substring((ROOT + "/catalog/").length(), path.length() - "/preview".length());
                sendCatalogPreview(exchange, keyId);
            } else if ("PATCH".equals(method) && path.startsWith(ROOT + "/catalog/")) {
                updateCatalogStatus(exchange, path.substring((ROOT + "/catalog/").length()), playerUuid);
            } else if ("GET".equals(method) && path.equals(ROOT + "/pronunciations")) {
                sendPronunciations(exchange);
            } else if ("POST".equals(method) && path.equals(ROOT + "/pronunciations")) {
                upsertPronunciation(exchange, playerUuid);
            } else {
                WebAuthHelper.sendError(exchange, 404, "Not Found");
            }
        } catch (RequestBodyReader.PayloadTooLargeException e) {
            WebAuthHelper.sendError(exchange, 413, "Request body too large");
        } catch (IllegalArgumentException e) {
            WebAuthHelper.sendError(exchange, 400, e.getMessage());
        }
    }

    private static void sendCatalog(HttpExchange exchange) throws IOException {
        var snapshot = SpeechCatalog.snapshot();
        JsonObject response = new JsonObject();
        response.addProperty("schemaVersion", snapshot.schemaVersion());
        response.addProperty("keyFormatVersion", snapshot.keyFormatVersion());
        response.addProperty("revision", snapshot.revision());
        response.addProperty("updatedAt", snapshot.updatedAt().toString());
        JsonArray entries = new JsonArray();
        snapshot.entries().forEach(entry -> entries.add(catalogEntryJson(entry)));
        response.add("entries", entries);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private static JsonObject catalogEntryJson(SpeechCatalogEntry entry) {
        JsonObject json = new JsonObject();
        json.addProperty("keyId", entry.persistenceId());
        json.addProperty("voiceProfile", entry.key().voiceProfile().value());
        json.addProperty("locale", entry.key().locale().toLanguageTag());
        json.addProperty("semanticId", entry.key().semanticId());
        json.addProperty("pronunciationRevision", entry.key().pronunciationRevision());
        json.addProperty("synthesisProfileRevision", entry.key().synthesisProfileRevision());
        json.addProperty("absAudioAssetId", entry.absAudioAssetId());
        json.addProperty("contentHash", entry.contentHash());
        json.addProperty("granularity", entry.granularity().name());
        json.addProperty("status", entry.status().name());
        json.addProperty("origin", entry.origin().name());
        entry.manualProductionStatus().ifPresent(value -> json.addProperty("manualProductionStatus", value.name()));
        json.addProperty("createdAt", entry.createdAt().toString());
        entry.reviewProvenance().ifPresent(value -> json.add("reviewProvenance", reviewProvenanceJson(value)));
        json.add("metadata", GSON.toJsonTree(entry.metadata()));
        return json;
    }

    private static void updateCatalogStatus(HttpExchange exchange, String keyId, UUID reviewer) throws IOException {
        JsonObject body = readRequestJson(exchange);
        SpeechAssetStatus status = SpeechAssetStatus.valueOf(requiredString(body, "status"));
        if (!SpeechCatalog.updateStatus(keyId, status,
                reviewProvenance(reviewer, optionalString(body, "reason")))) {
            WebAuthHelper.sendError(exchange, 404, "Catalog entry not found");
            return;
        }
        sendCatalog(exchange);
    }

    private static void sendCatalogPreview(HttpExchange exchange, String keyId) throws IOException {
        SpeechCatalogEntry entry = SpeechCatalog.snapshot().findByPersistenceId(keyId).orElse(null);
        if (entry == null) {
            WebAuthHelper.sendError(exchange, 404, "Catalog entry not found");
            return;
        }
        var asset = SpeechAudioAssetStore.resolve(entry.absAudioAssetId()).orElse(null);
        if (asset == null) {
            WebAuthHelper.sendError(exchange, 404, "Catalog audio asset is unavailable");
            return;
        }
        long size = Files.size(asset);
        exchange.getResponseHeaders().set("Content-Type", "audio/ogg");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, size);
        try (OutputStream output = exchange.getResponseBody()) {
            Files.copy(asset, output);
        }
    }

    private static void sendPronunciations(HttpExchange exchange) throws IOException {
        var snapshot = PronunciationDictionary.snapshot();
        JsonObject response = new JsonObject();
        response.addProperty("schemaVersion", snapshot.schemaVersion());
        response.addProperty("revision", snapshot.revision());
        response.addProperty("updatedAt", snapshot.updatedAt().toString());
        JsonArray entries = new JsonArray();
        snapshot.entries().forEach(entry -> entries.add(pronunciationJson(entry)));
        response.add("entries", entries);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private static JsonObject pronunciationJson(PronunciationEntry entry) {
        JsonObject json = new JsonObject();
        json.addProperty("semanticId", entry.semanticId());
        json.addProperty("locale", entry.locale().toLanguageTag());
        json.addProperty("displayText", entry.displayText());
        json.addProperty("reading", entry.reading());
        json.addProperty("strategy", entry.strategy().name());
        json.addProperty("providerNotation", entry.providerNotation());
        json.add("providerOverrides", GSON.toJsonTree(entry.providerOverrides()));
        json.addProperty("revision", entry.revision());
        json.addProperty("reviewStatus", entry.reviewStatus().name());
        entry.reviewProvenance().ifPresent(value -> json.add("reviewProvenance", reviewProvenanceJson(value)));
        return json;
    }

    private static void upsertPronunciation(HttpExchange exchange, UUID reviewer) throws IOException {
        JsonObject body = readRequestJson(exchange);
        if (body.has("providerOverrides") && !body.get("providerOverrides").isJsonObject()) {
            throw new IllegalArgumentException("providerOverrides must be a JSON object");
        }
        JsonObject overridesJson = body.has("providerOverrides")
                ? body.getAsJsonObject("providerOverrides") : new JsonObject();
        Map<String, Object> overrides = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> item : overridesJson.entrySet()) {
            overrides.put(item.getKey(), GSON.fromJson(item.getValue(), Object.class));
        }
        ReviewStatus reviewStatus = ReviewStatus.valueOf(requiredString(body, "reviewStatus"));
        PronunciationEntry entry = new PronunciationEntry(
                requiredString(body, "semanticId"),
                Locale.forLanguageTag(requiredString(body, "locale")),
                requiredString(body, "displayText"),
                optionalString(body, "reading"),
                PronunciationStrategy.valueOf(requiredString(body, "strategy")),
                optionalString(body, "providerNotation"),
                overrides,
                requiredInt(body, "revision"), reviewStatus,
                reviewStatus == ReviewStatus.UNREVIEWED ? java.util.Optional.empty()
                        : java.util.Optional.of(reviewProvenance(reviewer, optionalString(body, "reason"))));
        PronunciationDictionary.upsert(entry);
        sendPronunciations(exchange);
    }

    private static SpeechReviewProvenance reviewProvenance(UUID reviewer, String reason) {
        return new SpeechReviewProvenance(SpeechActorRef.player(reviewer), GlobalAuthorizationScope.INSTANCE,
                java.time.Instant.now(), reason.isBlank() ? java.util.Optional.empty()
                        : java.util.Optional.of(reason));
    }

    private static JsonObject reviewProvenanceJson(SpeechReviewProvenance value) {
        JsonObject json = new JsonObject();
        json.addProperty("reviewerType", value.reviewer().type().name());
        json.addProperty("scope", reviewScopeLabel(value.scope()));
        json.addProperty("reviewedAt", value.reviewedAt().toString());
        value.reason().ifPresent(reason -> json.addProperty("reason", reason));
        return json;
    }

    private static String reviewScopeLabel(io.github.liquidcatmofu.abs.authorization.AuthorizationScope scope) {
        return scope == GlobalAuthorizationScope.INSTANCE ? "GLOBAL" : scope.toString();
    }

    private static String requiredString(JsonObject body, String field) {
        if (!body.has(field) || !body.get(field).isJsonPrimitive()
                || !body.getAsJsonPrimitive(field).isString()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return body.get(field).getAsString();
    }

    private static String optionalString(JsonObject body, String field) {
        if (!body.has(field)) return "";
        if (!body.get(field).isJsonPrimitive() || !body.getAsJsonPrimitive(field).isString()) {
            throw new IllegalArgumentException(field + " must be a string");
        }
        return body.get(field).getAsString();
    }

    private static int requiredInt(JsonObject body, String field) {
        if (!body.has(field) || !body.get(field).isJsonPrimitive()
                || !body.getAsJsonPrimitive(field).isNumber()) {
            throw new IllegalArgumentException(field + " must be a non-negative integer");
        }
        String value = body.get(field).getAsString();
        if (!value.matches("0|[1-9][0-9]*")) throw new IllegalArgumentException(field + " must be a non-negative integer");
        try {
            return Integer.parseInt(value);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(field + " must be an integer", e);
        }
    }

    private static JsonObject readRequestJson(HttpExchange exchange) throws IOException {
        try {
            return RequestBodyReader.readJson(exchange);
        } catch (RequestBodyReader.PayloadTooLargeException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("invalid JSON body", e);
        }
    }
}
