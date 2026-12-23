package io.github.liquidcatmofu.abs.server.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.io.AtomicFiles;
import io.github.liquidcatmofu.abs.library.*;
import io.github.liquidcatmofu.abs.server.AudioTransferService;
import io.github.liquidcatmofu.abs.ttsbridge.TTSBridge;
import io.github.liquidcatmofu.abs.ttsbridge.TTSBridgeRegistry;
import io.github.liquidcatmofu.abs.ttsbridge.TTSSynthesisException;
import io.github.liquidcatmofu.abs.ttsbridge.TTSSynthesisRequest;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.function.Function;

import static io.github.liquidcatmofu.abs.library.FolderAccess.Permission.*;
import static io.github.liquidcatmofu.abs.server.web.WebAuthHelper.sendError;

/** Session identity, independent method permissions, and display-only projections. */
public final class LibraryApiHandler implements HttpHandler {
    private static final Gson GSON = new GsonBuilder().serializeNulls()
            .addSerializationExclusionStrategy(new com.google.gson.ExclusionStrategy() {
                public boolean shouldSkipClass(Class<?> type) { return false; }
                public boolean shouldSkipField(com.google.gson.FieldAttributes field) {
                    return field.getName().equals("createdBy") || field.getName().equals("uploadedBy");
                }
            }).create();
    private static final int MAX_UPLOAD_BYTES = 64 * 1024 * 1024;
    private final Semaphore synthesisSlots = new Semaphore(2);
    private final Function<UUID, Identity> online;

    @FunctionalInterface
    interface SourceCleaner { void delete(Path path) throws IOException; }
    private final SourceCleaner cleaner;

    record Identity(String name, boolean operator) {}

    public LibraryApiHandler(MinecraftServer server) {
        this(id -> {
            var player = server.getPlayerList().getPlayer(id);
            if (player == null) throw new LibraryAccess.Denied();
            return new Identity(player.getGameProfile().getName(), server.getPlayerList().isOp(player.getGameProfile()));
        });
    }

    LibraryApiHandler(Function<UUID, Identity> online) {
        this(online, Files::deleteIfExists);
    }

    LibraryApiHandler(Function<UUID, Identity> online, SourceCleaner cleaner) {
        this.cleaner = cleaner;
        this.online = online;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        UUID token = WebAuthHelper.extractSessionToken(exchange).orElse(null);
        UUID player = WebSessionStore.getPlayerUuid(token).orElse(null);
        if (player == null) {
            sendError(exchange, 401, "Unauthorized");
            return;
        }
        if (!WebAuthHelper.validateMutationHeader(exchange)) return;
        LibraryAccess actor = new LibraryAccess(player, () -> {
            if (WebSessionStore.getPlayerUuid(token).filter(player::equals).isEmpty()) throw new LibraryAccess.Denied();
            return online.apply(player).operator();
        });
        try {
            String path = exchange.getRequestURI().getPath().substring("/api/library".length());
            String method = exchange.getRequestMethod();
            if (path.isEmpty() || path.equals("/")) {
                root(exchange, method, actor);
                return;
            }
            String[] parts = path.substring(1).split("/", -1);
            String folder = parts[0];
            if (parts.length > 4 || Arrays.asList(parts).contains("") || !ABSLibrary.isSafeId(folder)
                    || (parts.length >= 3 && !ABSLibrary.isSafeId(parts[2]))) throw new IllegalArgumentException();
            String type = parts.length > 1 ? parts[1] : "";
            String id = parts.length >= 3 ? parts[2] : null;
            if (type.equals("changes")) {
                changes(exchange, actor, folder, parts, method);
                return;
            }
            if (parts.length == 4 && (!method.equals("GET") || !parts[3].equals("preview")
                    || !(type.equals("audio") || type.equals("tts")))) throw new IllegalArgumentException();
            switch (method) {
                case "GET" -> read(exchange, actor, folder, type, id, parts.length == 4);
                case "DELETE" -> delete(exchange, actor, folder, type, id);
                case "PATCH", "POST" -> {
                    if (type.equals("permissions") && method.equals("PATCH") && id == null) {
                        configure(exchange, actor, folder);
                    } else {
                        write(exchange, actor, folder, type, id, method.equals("POST"));
                    }
                }
                default -> sendError(exchange, 405, "Method Not Allowed");
            }
        } catch (io.github.liquidcatmofu.abs.authorization.AuthorizationFeatureUnavailableException unavailable) {
            WebAuthHelper.sendFeatureError(exchange, unavailable);
        } catch (ManagementState.ReconciliationRequired uncertain) {
            AudioBoundsSystem.LOGGER.error("ABS: management snapshot needs reconciliation", uncertain);
            respond(exchange, 503, Map.of("request", uncertain.request(), "status", "UNKNOWN"));
        } catch (LibraryAccess.Denied denied) {
            sendError(exchange, 404, "Not found");
        } catch (LibraryAccess.ConfirmationRequired confirm) {
            sendError(exchange, 409, "Confirm Others CONFIGURE and loss of your own permissions");
        } catch (LibraryAccess.NonEmpty blocked) {
            sendError(exchange, 409, "Only empty leaf folders can be deleted");
        } catch (LibraryAccess.Conflict stale) {
            sendError(exchange, 409, "Resource changed. Refresh and retry.");
        } catch (RequestBodyReader.PayloadTooLargeException | AtomicFiles.SizeLimitExceededException large) {
            sendError(exchange, 413, "Request body too large");
        } catch (IllegalArgumentException | LibraryAudio.EmptyUploadException invalid) {
            sendError(exchange, 400, "Invalid Library request");
        } catch (TTSSynthesisException failure) {
            sendSynthesisError(exchange, failure);
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            AudioBoundsSystem.LOGGER.error("ABS: Library request failed", failure);
            sendError(exchange, 500, "Library operation failed");
        }
    }

    private Identity lookup(UUID id) {
        try {
            return online.apply(id);
        } catch (LibraryAccess.Denied offline) {
            return new Identity(id.toString(), false);
        }
    }

    private void changes(HttpExchange exchange, LibraryAccess actor, String folder, String[] parts,
                         String method) throws IOException {
        io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry
                .requireFeature("library_acl");
        var service = new LibraryChanges(actor, id -> lookup(id).operator(), id -> lookup(id).name());
        LibraryChanges.Result result;
        if (method.equals("GET") && parts.length == 3) {
            result = service.inspect(folder, UUID.fromString(parts[2]));
        } else if (method.equals("POST") && parts.length == 4) {
            UUID id = UUID.fromString(parts[2]);
            if (!body(exchange).keySet().isEmpty()) throw new IllegalArgumentException();
            result = switch (parts[3]) {
                case "approve" -> service.approve(folder, id);
                case "commit" -> service.commit(folder, id);
                default -> throw new IllegalArgumentException();
            };
        } else if (method.equals("POST") && parts.length == 2) {
            JsonObject data = body(exchange);
            var kind = LibraryChange.Kind.valueOf(string(data, "kind"));
            String target = string(data, "target");
            if (kind == LibraryChange.Kind.RECOVERY) {
                if (!data.keySet().equals(Set.of("kind", "target", "revision", "reason")))
                    throw new IllegalArgumentException();
                result = service.overrideOwner(folder, revision(data), UUID.fromString(target), string(data, "reason"));
            } else {
                if (!data.keySet().equals(Set.of("kind", "target", "revision", "minutes"))
                        || !data.get("minutes").toString().matches("[1-9][0-9]{0,8}"))
                    throw new IllegalArgumentException();
                result = service.propose(folder, revision(data), kind, target,
                        java.time.Duration.ofMinutes(data.get("minutes").getAsInt()));
            }
        } else throw new IllegalArgumentException();
        respond(exchange, result.status().equals("PENDING") ? 202 : 200, result);
    }

    private void root(HttpExchange exchange, String method, LibraryAccess actor) throws IOException {
        if (method.equals("GET")) {
            var identity = online.apply(actor.player());
            try {
                actor.locked(v -> ABSLibrary.ensureRoot(actor.player(), identity.name()));
            } catch (ABSLibrary.IncompleteScan incomplete) {
                // Healthy folders and request inspection remain available without creating a replacement.
                AudioBoundsSystem.LOGGER.warn("ABS: skipped automatic Library root creation: {}", incomplete.getMessage());
            }
            var view = actor.viewForRead();
            var folders = view.list().stream().map(f -> folderJson(view, f.id())).toList();
            respond(exchange, 200, folders);
        } else if (method.equals("POST")) {
            JsonObject body = body(exchange);
            String parent = string(body, "parentId");
            String name = string(body, "displayName");
            if (!body.keySet().equals(Set.of("parentId", "displayName"))) throw new IllegalArgumentException();
            Object response = actor.locked(v -> {
                var ticket = v.require(parent, WRITE);
                var child = ABSLibrary.createSubFolder(ticket.folder(), name);
                return ticket.access().allows(READ) ? folderJson(v, child.id()) : Map.of("ok", true);
            });
            respond(exchange, 201, response);
        } else sendError(exchange, 405, "Method Not Allowed");
    }

    private static Object folderJson(LibraryAccess.View view, String id) {
        var ticket = view.require(id, READ);
        var folder = view.visible(id);
        JsonObject json = permissionJson(ticket);
        json.addProperty("id", id);
        json.addProperty("displayName", folder.displayName());
        json.addProperty("parentId", folder.parentId());
        json.addProperty("root", ticket.folder().isRoot());
        // Existing root IDs may reveal creator UUIDs. Do not disclose hidden ancestry through the owner fields.
        if (ticket.access().kind() == FolderAccess.Kind.OWNER || ticket.access().kind() == FolderAccess.Kind.OP) {
            json.addProperty("ownerName", folder.ownerName());
            json.addProperty("ownerUuid", folder.ownerUuid().toString());
        }
        return json;
    }

    private static JsonObject permissionJson(LibraryAccess.Ticket ticket) {
        var folder = ticket.folder();
        JsonObject json = new JsonObject();
        json.addProperty("revision", folder.revision());
        json.add("permissions", GSON.toJsonTree(names(ticket.access().permissions())));
        json.addProperty("accessClass", ticket.access().kind().name());
        if (ticket.access().allows(CONFIGURE)) {
            json.add("organization", GSON.toJsonTree(names(folder.permissionBits())));
            json.add("others", GSON.toJsonTree(names(folder.permissionBits() >>> 3)));
        }
        return json;
    }

    private static List<String> names(int mask) {
        List<String> names = new ArrayList<>();
        if ((mask & 1) != 0) names.add("READ");
        if ((mask & 2) != 0) names.add("WRITE");
        if ((mask & 4) != 0) names.add("CONFIGURE");
        return names;
    }

    private static int permissions(JsonObject body, String key) {
        if (!body.has(key) || !body.get(key).isJsonArray()) throw new IllegalArgumentException();
        int mask = 0;
        for (var item : body.getAsJsonArray(key)) {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
            mask |= switch (FolderAccess.Permission.valueOf(item.getAsString())) {
                case READ -> 1;
                case WRITE -> 2;
                case CONFIGURE -> 4;
            };
        }
        return mask;
    }

    private static long revision(JsonObject body) {
        var value = body.get("revision");
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException();
        return Long.parseLong(value.getAsString());
    }

    private static boolean confirmed(JsonObject body, String key) {
        return body.has(key) && body.get(key).isJsonPrimitive()
                && body.getAsJsonPrimitive(key).isBoolean() && body.get(key).getAsBoolean();
    }

    private void configure(HttpExchange exchange, LibraryAccess actor, String id) throws IOException {
        io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry
                .requireFeature("library_acl");
        JsonObject body = body(exchange);
        if (!Set.of("revision", "organization", "others", "confirmOthersConfigure", "confirmSelfLoss")
                .containsAll(body.keySet())) throw new IllegalArgumentException();
        int bits = permissions(body, "organization") | (permissions(body, "others") << 3);
        long revision = revision(body);
        actor.configure(id, revision, bits, confirmed(body, "confirmOthersConfigure"),
                confirmed(body, "confirmSelfLoss"));
        respond(exchange, 200, Map.of("ok", true, "childrenChanged", false,
                "othersBroader", ((bits >>> 3) & ~bits) != 0));
    }

    private void read(HttpExchange exchange, LibraryAccess actor, String folder, String type,
                      String id, boolean preview) throws IOException {
        if (type.equals("permissions") && id == null) {
            respond(exchange, 200, permissionJson(actor.begin(folder, CONFIGURE)));
            return;
        }
        if (preview) {
            var media = actor.preview(folder, type, id);
            byte[] bytes;
            try {
                // Web RPC worker. No management or Library monitor during file I/O.
                bytes = AudioTransferService.readAudio(media.path(), media.hash());
            } catch (IOException invalid) {
                throw new LibraryAccess.Denied();
            }
            if (!media.equals(actor.preview(folder, type, id))) throw new LibraryAccess.Denied();
            serveOgg(exchange, bytes);
            return;
        }
        var view = actor.viewForRead();
        view.require(folder, READ);
        Object result = switch (type) {
            case "" -> folderJson(view, folder);
            case "audio" -> id == null ? LibraryAudio.list(folder)
                    : LibraryAudio.load(folder, id).orElseThrow(LibraryAccess.Denied::new);
            case "tts" -> id == null ? LibraryTts.list(folder)
                    : LibraryTts.load(folder, id).orElseThrow(LibraryAccess.Denied::new);
            case "sequences" -> id == null ? LibrarySequence.list(folder).stream().filter(view::canReadSteps).toList()
                    : LibrarySequence.load(folder, id).filter(view::canReadSteps).orElseThrow(LibraryAccess.Denied::new);
            default -> throw new LibraryAccess.Denied();
        };
        if (!view.current()) throw new LibraryAccess.Denied();
        respond(exchange, 200, result);
    }

    private void write(HttpExchange exchange, LibraryAccess actor, String folder, String type,
                       String id, boolean create) throws Exception {
        var ticket = actor.begin(folder, WRITE);
        if (type.isEmpty() ? create || id != null : create != (id == null)) throw new IllegalArgumentException();
        Object result;
        if (type.equals("audio") && create) {
            String raw = exchange.getRequestHeaders().getFirst("X-Filename");
            if (raw == null || raw.isBlank()) throw new IllegalArgumentException();
            try (var data = exchange.getRequestBody()) {
                result = LibraryAudio.importAudio(actor, folder, data, MAX_UPLOAD_BYTES,
                        URLDecoder.decode(raw, StandardCharsets.UTF_8));
            }
        } else {
            JsonObject body = body(exchange);
            if (body.has("revision") && revision(body) != ticket.folder().revision()) throw new LibraryAccess.Conflict();
            if (type.equals("tts")) {
                synthesize(exchange, actor, ticket, id, body);
                return;
            }
            result = actor.publish(ticket, v -> switch (type) {
                case "" -> {
                    ABSLibrary.rename(ticket.folder(), string(body, "displayName"));
                    yield null;
                }
                case "audio" -> LibraryAudio.rename(folder, id, string(body, "displayName"));
                case "sequences" -> {
                    String name = body.has("displayName") ? string(body, "displayName") : null;
                    List<SequenceStep> steps = body.has("steps") ? parseSteps(body) : null;
                    if (create) {
                        if (steps == null) steps = List.of();
                        v.checkSteps(steps);
                        yield LibrarySequence.create(folder, name, steps, actor.player());
                    }
                    var previous = LibrarySequence.load(folder, id).orElseThrow(LibraryAccess.Denied::new);
                    v.checkSteps(steps == null ? previous.steps : steps);
                    yield LibrarySequence.update(folder, id, name, steps);
                }
                default -> throw new LibraryAccess.Denied();
            });
        }
        var view = actor.viewForRead();
        boolean disclose = ticket.access().allows(READ) && view.readable(folder)
                && (!(result instanceof SequenceEntry sequence) || view.canReadSteps(sequence));
        respond(exchange, create ? 201 : 200, disclose
                ? (type.isEmpty() ? folderJson(view, folder) : result) : Map.of("ok", true));
    }

    private void synthesize(HttpExchange exchange, LibraryAccess actor, LibraryAccess.Ticket ticket,
                            String id, JsonObject body) throws Exception {
        TTSBridge bridge = TTSBridgeRegistry.get();
        if (bridge == null) {
            sendError(exchange, 503, "TTS addon unavailable");
            return;
        }
        String folder = ticket.folder().id();
        TTSSynthesisRequest request = new TTSSynthesisRequest();
        request.engineId = string(body, "engineId");
        request.speakerId = string(body, "speakerId");
        request.text = string(body, "text");
        if (request.text.length() > 10000) {
            sendError(exchange, 413, "Text too long");
            return;
        }
        if (body.has("params") && body.get("params").isJsonObject()) {
            for (var param : body.getAsJsonObject("params").entrySet()) {
                if (!param.getValue().isJsonPrimitive()) throw new IllegalArgumentException();
                double value = param.getValue().getAsDouble();
                if (!Double.isFinite(value)) throw new IllegalArgumentException();
                request.params.put(param.getKey(), value);
            }
        }
        String displayName = optional(body, "displayName");
        String speakerName = optional(body, "speakerName");
        if (!acquireSynthesisSlot(exchange)) return;
        try {
            var result = LibraryTts.synthesize(actor, ticket, id, displayName, request, speakerName, bridge);
            boolean disclose = ticket.access().allows(READ) && actor.viewForRead().readable(folder);
            respond(exchange, id != null || (disclose && result.duplicate()) ? 200 : 201,
                    disclose ? result.entry() : Map.of("ok", true));
        } finally {
            synthesisSlots.release();
        }
    }

    private void delete(HttpExchange exchange, LibraryAccess actor, String folder, String type, String id)
            throws IOException {
        if (type.isEmpty() && id == null) {
            long revision = revision(body(exchange));
            var plan = actor.planDeletion(folder);
            if (plan.revisions().get(folder) != revision) throw new LibraryAccess.Conflict();
            actor.deleteEmptyFolder(plan);
        } else {
            if (id == null) throw new IllegalArgumentException();
            Optional<Path> source = actor.locked(v -> {
                v.require(folder, CONFIGURE);
                if (type.equals("audio")) return LibraryAudio.unregister(folder, id);
                boolean deleted = switch (type) {
                    case "tts" -> LibraryTts.delete(folder, id);
                    case "sequences" -> LibrarySequence.delete(folder, id);
                    default -> false;
                };
                if (!deleted) throw new LibraryAccess.Denied();
                return Optional.empty();
            });
            source.ifPresent(this::cleanSource);
        }
        respond(exchange, 200, Map.of("deleted", true));
    }

    private void cleanSource(Path path) {
        try {
            if (Files.isSymbolicLink(path.getParent()) || Files.isSymbolicLink(path.getParent().getParent())
                    || !Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
            cleaner.delete(path);
        } catch (IOException | SecurityException failure) {
            AudioBoundsSystem.LOGGER.warn("ABS: audio unregistered, could not remove source {}", path, failure);
        }
    }

    private static void respond(HttpExchange exchange, int status, Object result) throws IOException {
        WebAuthHelper.sendJson(exchange, status, GSON.toJson(result));
    }

    private static String optional(JsonObject body, String key) {
        if (!body.has(key) || body.get(key).isJsonNull()) return null;
        if (!body.get(key).isJsonPrimitive() || !body.getAsJsonPrimitive(key).isString())
            throw new IllegalArgumentException();
        return body.get(key).getAsString().trim();
    }

    private static String string(JsonObject body, String key) {
        String value = optional(body, key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException();
        return value;
    }

    private static JsonObject body(HttpExchange exchange) throws IOException {
        try {
            JsonObject result = RequestBodyReader.readJson(exchange);
            if (result == null) throw new IllegalArgumentException();
            return result;
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException(invalid);
        }
    }

    private static List<SequenceStep> parseSteps(JsonObject body) {
        if (!body.get("steps").isJsonArray()) throw new IllegalArgumentException();
        List<SequenceStep> steps = new ArrayList<>();
        for (var item : body.getAsJsonArray("steps")) {
            if (!item.isJsonObject()) throw new IllegalArgumentException();
            steps.add(GSON.fromJson(item, SequenceStep.class));
        }
        return steps;
    }

    private void serveOgg(HttpExchange exchange, byte[] bytes) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "audio/ogg");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private boolean acquireSynthesisSlot(HttpExchange exchange) throws IOException {
        if (synthesisSlots.tryAcquire()) {
            return true;
        }
        exchange.getResponseHeaders().set("Retry-After", "2");
        WebAuthHelper.sendError(exchange, 429, "Too many concurrent TTS synthesis requests");
        return false;
    }

    static void sendSynthesisError(HttpExchange exchange, TTSSynthesisException error) throws IOException {
        switch (error.kind()) {
            case UNAVAILABLE -> WebAuthHelper.sendError(exchange, 503, "TTS Provider に接続できません");
            case TIMEOUT -> WebAuthHelper.sendError(exchange, 504, "TTS Provider がタイムアウトしました");
            case HTTP_ERROR -> WebAuthHelper.sendError(exchange, 502,
                    "TTS Provider がエラーを返しました (HTTP " + error.providerStatus() + ")");
            case INVALID_RESPONSE -> WebAuthHelper.sendError(exchange, 502,
                    "TTS Provider の応答を解析できませんでした");
            case TRANSCODE -> WebAuthHelper.sendError(exchange, 502,
                    "FFmpegで音声を変換できませんでした。abs-tts.toml の ffmpeg.path を確認してください");
        }
    }

}
