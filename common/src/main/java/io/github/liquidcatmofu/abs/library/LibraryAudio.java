package io.github.liquidcatmofu.abs.library;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.audio.FfmpegTranscoder;
import io.github.liquidcatmofu.abs.io.AtomicFiles;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

public final class LibraryAudio {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private LibraryAudio() {}

    private static Path audioDir(String folderId) {
        return ABSLibrary.getRoot().resolve(folderId).resolve("audio");
    }

    public static List<AudioEntry> list(String folderId) {
        List<AudioEntry> result = new ArrayList<>();
        if (ABSLibrary.loadFolder(folderId).isEmpty()) return result;
        Path dir = audioDir(folderId);
        if (!Files.isDirectory(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return result;
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> p.getFileName().toString().endsWith(".json")).forEach(p -> {
                try {
                    String name = p.getFileName().toString();
                    load(folderId, name.substring(0, name.length() - 5)).ifPresent(result::add);
                } catch (RuntimeException e) {
                    AudioBoundsSystem.LOGGER.error("ABS: failed to read audio metadata {}", p, e);
                }
            });
        } catch (IOException | RuntimeException e) {
            AudioBoundsSystem.LOGGER.error("ABS: failed to list audio in {}", folderId, e);
        }
        result.sort((a, b) -> Long.compare(b.uploadedAt, a.uploadedAt));
        return result;
    }

    public static Optional<AudioEntry> load(String folderId, String audioId) {
        if (!ABSLibrary.isSafeId(audioId) || ABSLibrary.loadFolder(folderId).isEmpty()) {
            return Optional.empty();
        }
        Path meta = audioDir(folderId).resolve(audioId + ".json");
        if (Files.isSymbolicLink(meta.getParent()) || !Files.isRegularFile(meta, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        try {
            return Optional.ofNullable(GSON.fromJson(Files.readString(meta, StandardCharsets.UTF_8), AudioEntry.class)).filter(entry -> audioId.equals(entry.id));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    @FunctionalInterface
    interface Converter {
        byte[] convert(Path input, String extension) throws IOException, InterruptedException;
    }

    public static AudioEntry importAudio(LibraryAccess actor, String folderId, InputStream data,
                                         long maxBytes, String name) throws IOException, InterruptedException {
        return importAudio(actor, folderId, data, maxBytes, name, FfmpegTranscoder::toOgg);
    }

    static AudioEntry importAudio(LibraryAccess actor, String folderId, InputStream data, long maxBytes,
                                  String name, Converter converter) throws IOException, InterruptedException {
        var ticket = actor.begin(folderId, FolderAccess.Permission.WRITE);
        String ext = extensionOf(name);
        String id = UUID.randomUUID().toString();
        Path dir = audioDir(folderId);
        Path source = Files.createTempFile(ABSLibrary.getRoot(), ".upload-", "." + ext);
        try {
            if (AtomicFiles.write(source, data, maxBytes) == 0) throw new EmptyUploadException();
            byte[] ogg = converter.convert(source, ext);
            try (PreparedMedia media = PreparedMedia.stage(id, ogg)) {
                AudioEntry entry = new AudioEntry();
                entry.id = id;
                entry.displayName = stripExtension(name);
                entry.originalName = name;
                entry.srcFile = id + ".src." + ext;
                entry.cacheFile = media.fileName();
                entry.contentHash = media.hash();
                entry.durationTicks = media.duration();
                entry.uploadedBy = actor.player().toString();
                entry.uploadedAt = System.currentTimeMillis();
                return actor.publish(ticket, view -> {
                    Path target = dir.resolve(entry.srcFile);
                    Files.move(source, target);
                    try {
                        media.publish(dir.resolve(id + ".json"), GSON.toJson(entry));
                    } catch (IOException error) {
                        Files.deleteIfExists(target);
                        throw error;
                    }
                    return entry;
                });
            }
        } finally {
            Files.deleteIfExists(source);
        }
    }

    public static AudioEntry rename(String folderId, String id, String name) throws IOException {
        AudioEntry entry = load(folderId, id).orElseThrow(LibraryAccess.Denied::new);
        entry.displayName = name;
        AtomicFiles.writeString(audioDir(folderId).resolve(id + ".json"), GSON.toJson(entry), StandardCharsets.UTF_8);
        return entry;
    }

    public static final class EmptyUploadException extends IOException {
        public EmptyUploadException() {
            super("Empty upload");
        }
    }

    public static boolean delete(String folderId, String audioId) throws IOException {
        AudioEntry entry = load(folderId, audioId).orElse(null);
        if (entry == null) return false;
        Path dir = audioDir(folderId);
        // Unpublish first. Cache files may still be in use by an active playback session.
        Files.delete(dir.resolve(audioId + ".json"));
        if (entry.srcFile != null && entry.srcFile.startsWith(audioId + ".src.")) {
            Optional<Path> source = resolveDirectChild(dir, entry.srcFile);
            if (source.isPresent()) Files.deleteIfExists(source.get());
        }
        return true;
    }

    public static Optional<Path> cacheFilePath(AudioEntry entry) {
        return entry == null ? Optional.empty() : ServerAudioCache.resolve(entry.cacheFile);
    }

    private static Optional<Path> resolveDirectChild(Path directory, String fileName) {
        if (directory == null || fileName == null || fileName.isBlank()) return Optional.empty();
        try {
            Path root = directory.toAbsolutePath().normalize();
            Path resolved = root.resolve(fileName).normalize();
            return root.equals(resolved.getParent()) ? Optional.of(resolved) : Optional.empty();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    // ── helpers ────────────────────────────────────────

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "bin";
        String ext = name.substring(dot + 1).toLowerCase().replaceAll("[^a-z0-9]", "");
        return ext.isEmpty() ? "bin" : ext;
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
