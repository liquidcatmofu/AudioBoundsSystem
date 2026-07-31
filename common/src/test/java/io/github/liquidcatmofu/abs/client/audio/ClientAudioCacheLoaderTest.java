package io.github.liquidcatmofu.abs.client.audio;

import io.github.liquidcatmofu.abs.audio.AudioContent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientAudioCacheLoaderTest {
    @TempDir Path tempDir;

    @Test
    void cacheHitSkipsDownloadAndDiscardsUnusedToken() throws Exception {
        byte[] audio = ogg("cached");
        String hash = AudioContent.sha256(audio);
        ClientAudioCache cache = new ClientAudioCache(tempDir, 1024);
        cache.put(hash, audio);
        AtomicInteger downloads = new AtomicInteger();
        AtomicInteger discards = new AtomicInteger();

        byte[] loaded = new ClientAudioCacheLoader().load(hash, cache, () -> {
            downloads.incrementAndGet();
            return ogg("unexpected");
        }, discards::incrementAndGet, error -> {});

        assertArrayEquals(audio, loaded);
        assertEquals(0, downloads.get());
        assertEquals(1, discards.get());
    }

    @Test
    void corruptedCacheFallsBackToDownloadAndRepairsEntry() throws Exception {
        byte[] audio = ogg("fresh");
        String hash = AudioContent.sha256(audio);
        ClientAudioCache cache = new ClientAudioCache(tempDir, 1024);
        cache.put(hash, audio);
        Files.write(tempDir.resolve(hash + ".ogg"), ogg("corrupt"));
        AtomicInteger downloads = new AtomicInteger();

        byte[] loaded = new ClientAudioCacheLoader().load(hash, cache, () -> {
            downloads.incrementAndGet();
            return audio;
        }, () -> {}, error -> {});

        assertArrayEquals(audio, loaded);
        assertEquals(1, downloads.get());
        assertArrayEquals(audio, cache.get(hash).orElseThrow());
    }

    @Test
    void concurrentRequestsForSameAudioDownloadOnce() throws Exception {
        byte[] audio = ogg("shared");
        String hash = AudioContent.sha256(audio);
        ClientAudioCache cache = new ClientAudioCache(tempDir, 1024);
        ClientAudioCacheLoader loader = new ClientAudioCacheLoader();
        AtomicInteger downloads = new AtomicInteger();
        AtomicInteger discards = new AtomicInteger();
        CountDownLatch requestsReady = new CountDownLatch(2);
        CountDownLatch startRequests = new CountDownLatch(1);
        CountDownLatch downloadStarted = new CountDownLatch(1);
        CountDownLatch releaseDownload = new CountDownLatch(1);

        var executor = Executors.newFixedThreadPool(2);
        try {
            var results = new ArrayList<java.util.concurrent.Future<byte[]>>();
            for (int i = 0; i < 2; i++) {
                results.add(executor.submit(() -> {
                    requestsReady.countDown();
                    assertTrue(startRequests.await(5, TimeUnit.SECONDS));
                    return loader.load(hash, cache, () -> {
                        downloads.incrementAndGet();
                        downloadStarted.countDown();
                        assertTrue(releaseDownload.await(5, TimeUnit.SECONDS));
                        return audio;
                    }, discards::incrementAndGet, error -> {});
                }));
            }
            assertTrue(requestsReady.await(5, TimeUnit.SECONDS));
            startRequests.countDown();
            assertTrue(downloadStarted.await(5, TimeUnit.SECONDS));
            releaseDownload.countDown();
            for (var result : results) assertArrayEquals(audio, result.get(5, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }

        assertEquals(1, downloads.get());
        assertEquals(1, discards.get());
    }

    private static byte[] ogg(String value) {
        return ("OggS-" + value).getBytes(StandardCharsets.UTF_8);
    }
}
