package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;
import io.github.liquidcatmofu.abs.server.SpeechAudioAssetStore;
import io.github.liquidcatmofu.abs.speech.SpeechCatalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** abs_cache の孤立ファイルをバックグラウンドで整理する。 */
public final class LibraryCacheMaintenance {
    private static ExecutorService executor;

    private LibraryCacheMaintenance() {}

    public static synchronized void start() {
        if (executor != null) return;
        if (ABSLibrary.getRoot() == null) return;

        long scanStartedAt = System.currentTimeMillis();
        executor = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "abs-library-maintenance");
            thread.setDaemon(true);
            return thread;
        });
        executor.submit(() -> runOnce(scanStartedAt));
    }

    public static synchronized void stop() {
        ExecutorService running = executor;
        executor = null;
        if (running == null) return;
        running.shutdown();
        try {
            if (!running.awaitTermination(5, TimeUnit.SECONDS)) running.shutdownNow();
        } catch (InterruptedException e) {
            running.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    static synchronized boolean isRunning() {
        return executor != null && !executor.isShutdown();
    }

    private static void runOnce(long scanStartedAt) {
        try {
            if (Thread.currentThread().isInterrupted()) return;
            // Rejected folders can still own cache files. Never sweep from a partial inventory.
            int speechRemoved = removeOrphanSpeechOgg(scanStartedAt);
            AudioBoundsSystem.LOGGER.info(
                    "ABS: library cache maintenance completed (static sweep suspended, removed {} speech orphans)",
                    speechRemoved);
        } catch (RuntimeException | IOException e) {
            AudioBoundsSystem.LOGGER.error("ABS: library cache maintenance failed", e);
        }
    }

    static int removeOrphanRootOgg(Path cacheRoot, Set<Path> referenced, long scanStartedAt) throws IOException {
        if (!Files.isDirectory(cacheRoot)) return 0;
        int removed = 0;
        try (Stream<Path> files = Files.list(cacheRoot)) {
            for (Path file : files.toList()) {
                if (!Files.isRegularFile(file)
                        || !file.getFileName().toString().endsWith(".ogg")
                        || referenced.contains(normalize(file))) {
                    continue;
                }
                FileTime modified = Files.getLastModifiedTime(file);
                if (modified.toMillis() >= scanStartedAt) continue;
                if (Files.deleteIfExists(file)) removed++;
            }
        }
        return removed;
    }

    static int removeOrphanSpeechOgg(long scanStartedAt) throws IOException {
        if (!SpeechCatalog.isInitialized()) return 0;
        Path speechRoot = SpeechAudioAssetStore.getDirectory();
        if (!Files.isDirectory(speechRoot)) return 0;
        Set<String> referencedHashes = new HashSet<>();
        SpeechCatalog.snapshot().entries().forEach(entry -> referencedHashes.add(entry.contentHash()));
        int removed = 0;
        try (Stream<Path> files = Files.list(speechRoot)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                if (Files.isSymbolicLink(file)
                        || !Files.isRegularFile(file)
                        || !name.matches("[0-9a-f]{64}\\.ogg")
                        || referencedHashes.contains(name.substring(0, 64))) {
                    continue;
                }
                if (Files.getLastModifiedTime(file).toMillis() >= scanStartedAt) continue;
                if (Files.deleteIfExists(file)) removed++;
            }
        }
        return removed;
    }

    private static Path normalize(Path path) {
        return path.toAbsolutePath().normalize();
    }
}
