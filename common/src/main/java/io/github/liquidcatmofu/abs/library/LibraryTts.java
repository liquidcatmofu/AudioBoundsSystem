package io.github.liquidcatmofu.abs.library;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;
import io.github.liquidcatmofu.abs.ttsbridge.TTSSynthesisRequest;
import io.github.liquidcatmofu.abs.ttsbridge.TTSBridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

public final class LibraryTts {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Set<String> ENTRY_FIELDS = Set.of("id", "displayName", "engineId",
            "speakerId", "speakerName", "text", "params", "cacheFile", "contentHash",
            "durationTicks", "playbackVerification", "createdBy", "createdAt");

    private LibraryTts() {}

    private static Path ttsDir(String folderId) {
        return ABSLibrary.getRoot().resolve(folderId).resolve("tts");
    }

    public static List<TtsEntry> list(String folderId) {
        List<TtsEntry> result = new ArrayList<>();
        if (ABSLibrary.loadFolder(folderId).isEmpty()) return result;
        Path dir = ttsDir(folderId);
        if (!Files.isDirectory(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return result;
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> p.getFileName().toString().endsWith(".json")).forEach(p -> {
                try {
                    String name = p.getFileName().toString();
                    load(folderId, name.substring(0, name.length() - 5)).ifPresent(result::add);
                } catch (RuntimeException e) {
                    AudioBoundsSystem.LOGGER.error("ABS: failed to read tts metadata {}", p, e);
                }
            });
        } catch (IOException | RuntimeException e) {
            AudioBoundsSystem.LOGGER.error("ABS: failed to list tts in {}", folderId, e);
        }
        result.sort((a, b) -> Long.compare(b.createdAt, a.createdAt));
        return result;
    }

    public static Optional<TtsEntry> load(String folderId, String id) {
        if (!ABSLibrary.isSafeId(id) || ABSLibrary.loadFolder(folderId).isEmpty()) {
            return Optional.empty();
        }
        Path meta = ttsDir(folderId).resolve(id + ".json");
        if (Files.isSymbolicLink(meta.getParent()) || !Files.isRegularFile(meta, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        try {
            return Optional.ofNullable(GSON.fromJson(Files.readString(meta, StandardCharsets.UTF_8), TtsEntry.class)).filter(entry -> id.equals(entry.id));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    public record Synthesis(TtsEntry entry, boolean duplicate) {}

    /** Synthesis and media staging run outside both authorization monitors. */
    public static Synthesis synthesize(LibraryAccess actor, LibraryAccess.Ticket ticket, String updateId,
                                      String displayName, TTSSynthesisRequest req, String speakerName,
                                      TTSBridge bridge) throws Exception {
        String folder = ticket.folder().id();
        boolean create = updateId == null;
        TtsEntry previous = create ? null : load(folder, updateId).orElseThrow(LibraryAccess.Denied::new);
        String expected = GSON.toJson(previous);
        if (create && ticket.access().allows(FolderAccess.Permission.READ)) {
            TtsEntry duplicate = findByRequest(folder, req).orElse(null);
            if (duplicate != null) {
                return new Synthesis(actor.publish(ticket, v -> load(folder, duplicate.id)
                        .filter(e -> sameSynthesisRequest(e, req)).orElseThrow(LibraryAccess.Conflict::new)), true);
            }
        }
        String id = create ? UUID.randomUUID().toString() : updateId;
        try (PreparedMedia media = PreparedMedia.stage(id, bridge.synthesize(req))) {
            TtsEntry entry = create ? new TtsEntry() : previous;
            entry.id = id;
            entry.displayName = displayName == null || displayName.isBlank() ? trimForName(req.text) : displayName;
            entry.engineId = req.engineId;
            entry.speakerId = req.speakerId;
            entry.speakerName = speakerName;
            entry.text = req.text;
            entry.params = req.params;
            entry.cacheFile = media.fileName();
            entry.contentHash = media.hash();
            entry.durationTicks = media.duration();
            entry.playbackVerification = media.verification();
            if (create) {
                entry.createdBy = actor.player().toString();
                entry.createdAt = System.currentTimeMillis();
            }
            // Serialize only final deduplication among TTS writers. The directory scan and Ogg
            // header reads must not block membership changes or other Library operations.
            synchronized (LibraryTts.class) {
                TtsEntry duplicate = create ? findByRequest(folder, req).orElse(null) : null;
                return actor.publish(ticket, v -> {
                    if (duplicate != null) {
                        return new Synthesis(load(folder, duplicate.id).filter(e -> sameSynthesisRequest(e, req))
                                .orElseThrow(LibraryAccess.Conflict::new), true);
                    }
                    if (!create && !expected.equals(GSON.toJson(load(folder, id).orElse(null)))) {
                        throw new LibraryAccess.Conflict();
                    }
                    Path target = ttsDir(folder).resolve(id + ".json");
                    media.publish(target, LibraryJson.preserve(target, GSON.toJson(entry), ENTRY_FIELDS));
                    return new Synthesis(entry, false);
                });
            }
        }
    }

    public static boolean delete(String folderId, String id) throws IOException {
        if (load(folderId, id).isEmpty()) return false;
        return Files.deleteIfExists(ttsDir(folderId).resolve(id + ".json"));
    }

    public static Optional<Path> cacheFilePath(TtsEntry entry) {
        return entry == null ? Optional.empty() : ServerAudioCache.resolve(entry.cacheFile);
    }

    /** 同一の合成入力を持ち、再利用可能なOggが存在するエントリを返す。 */
    public static Optional<TtsEntry> findByRequest(String folderId, TTSSynthesisRequest req) {
        if (!ABSLibrary.isSafeId(folderId) || req == null) return Optional.empty();
        for (TtsEntry entry : list(folderId)) {
            if (!sameSynthesisRequest(entry, req)) continue;
            Path cached = cacheFilePath(entry).orElse(null);
            if (cached != null && PreparedMedia.verified(cached, entry.contentHash, entry.durationTicks,
                    entry.playbackVerification)) return Optional.of(entry);
        }
        return Optional.empty();
    }

    private static String trimForName(String text) {
        if (text == null) return "TTS";
        String t = text.strip();
        return t.length() > 20 ? t.substring(0, 20) + "…" : t;
    }

    static boolean sameSynthesisRequest(TtsEntry entry, TTSSynthesisRequest req) {
        return entry != null && req != null
                && java.util.Objects.equals(entry.engineId, req.engineId)
                && java.util.Objects.equals(entry.speakerId, req.speakerId)
                && java.util.Objects.equals(entry.text, req.text)
                && normalizedParams(entry.params).equals(normalizedParams(req.params));
    }

    private static Map<String, Double> normalizedParams(Map<String, Double> params) {
        return params == null ? Map.of() : Map.copyOf(params);
    }
}
