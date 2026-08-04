package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.audio.OggAudioDuration;
import io.github.liquidcatmofu.abs.io.AtomicFiles;
import io.github.liquidcatmofu.abs.speech.RegisteredSpeechAsset;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

/**
 * Immutable content-addressed registration seam for Runtime Speech and Catalog assets.
 */
public final class SpeechAudioAssetStore {
    private static final long MAX_ASSET_BYTES = 64L * 1024L * 1024L;
    private static final String ID_PREFIX = "abs-speech:sha256:";
    private static final Object[] LOCKS = createLocks();
    private static volatile Path directory;

    private SpeechAudioAssetStore() {}

    public static synchronized void init(Path worldRoot) throws IOException {
        Path initialized = worldRoot.resolve("abs_cache").resolve("speech").toAbsolutePath().normalize();
        Files.createDirectories(initialized);
        directory = initialized;
    }

    public static RegisteredSpeechAsset register(byte[] ogg) throws IOException {
        if (ogg == null || ogg.length == 0 || ogg.length > MAX_ASSET_BYTES) {
            throw new IOException("speech asset size is invalid");
        }
        AudioContent.requireOgg(ogg);
        String hash = AudioContent.sha256(ogg);
        Path target = directory().resolve(hash + ".ogg");
        synchronized (lockFor(hash)) {
            if (!matchesExisting(target, hash)) {
                AtomicFiles.write(target, ogg);
            }
        }
        long ticks = OggAudioDuration.readDurationTicks(target);
        return new RegisteredSpeechAsset(ID_PREFIX + hash, hash, Duration.ofMillis(ticks * 50L));
    }

    public static Optional<Path> resolve(String audioAssetId) {
        if (audioAssetId == null || !audioAssetId.startsWith(ID_PREFIX)) return Optional.empty();
        String hash = audioAssetId.substring(ID_PREFIX.length());
        if (!AudioContent.isSha256(hash)) return Optional.empty();
        Path root = directory();
        Path resolved = root.resolve(hash + ".ogg").normalize();
        if (!root.equals(resolved.getParent())
                || Files.isSymbolicLink(resolved)
                || !Files.isRegularFile(resolved)) return Optional.empty();
        try {
            long size = Files.size(resolved);
            if (size == 0 || size > MAX_ASSET_BYTES) return Optional.empty();
            Path realRoot = root.toRealPath();
            Path realFile = resolved.toRealPath();
            return realRoot.equals(realFile.getParent()) ? Optional.of(realFile) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public static Path getDirectory() {
        return directory();
    }

    private static boolean matchesExisting(Path target, String expectedHash) {
        try {
            return !Files.isSymbolicLink(target)
                    && Files.isRegularFile(target)
                    && Files.size(target) <= MAX_ASSET_BYTES
                    && expectedHash.equals(AudioContent.sha256(Files.readAllBytes(target)));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static Path directory() {
        Path current = directory;
        if (current == null) throw new IllegalStateException("speech asset store is not initialized");
        return current;
    }

    private static Object lockFor(String hash) {
        return LOCKS[Math.floorMod(hash.hashCode(), LOCKS.length)];
    }

    private static Object[] createLocks() {
        Object[] locks = new Object[64];
        for (int i = 0; i < locks.length; i++) locks[i] = new Object();
        return locks;
    }
}
