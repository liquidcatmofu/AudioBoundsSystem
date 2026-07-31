package io.github.liquidcatmofu.abs.client.audio;

import io.github.liquidcatmofu.abs.audio.AudioContent;

import java.io.IOException;
import java.util.function.Consumer;
import java.util.concurrent.locks.ReentrantLock;

/** Coordinates cache lookup and transfer so identical audio is downloaded only once at a time. */
final class ClientAudioCacheLoader {
    private static final int LOCK_COUNT = 64;

    private final ReentrantLock[] locks = new ReentrantLock[LOCK_COUNT];

    ClientAudioCacheLoader() {
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new ReentrantLock();
        }
    }

    byte[] load(String contentHash, ClientAudioCache cache, Download download, Runnable discardToken,
                Consumer<IOException> cacheWriteFailure)
            throws IOException, InterruptedException {
        if (!ClientAudioCache.isValidHash(contentHash)) {
            byte[] downloaded = download.run();
            if (downloaded != null) AudioContent.requireOgg(downloaded);
            return downloaded;
        }

        ReentrantLock lock = locks[(contentHash.hashCode() & Integer.MAX_VALUE) % locks.length];
        lock.lockInterruptibly();
        try {
            if (cache != null) {
                var cached = cache.get(contentHash);
                if (cached.isPresent()) {
                    discardToken.run();
                    return cached.get();
                }
            }

            byte[] downloaded = download.run();
            if (downloaded == null) return null;
            AudioContent.requireOgg(downloaded);
            if (!contentHash.equals(AudioContent.sha256(downloaded))) {
                throw new IOException("Downloaded audio hash does not match play metadata");
            }
            if (cache != null) {
                try {
                    cache.put(contentHash, downloaded);
                } catch (IOException e) {
                    cacheWriteFailure.accept(e);
                }
            }
            return downloaded;
        } finally {
            lock.unlock();
        }
    }

    @FunctionalInterface
    interface Download {
        byte[] run() throws IOException, InterruptedException;
    }
}
