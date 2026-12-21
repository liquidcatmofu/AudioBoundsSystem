package io.github.liquidcatmofu.abs.library;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;
import io.github.liquidcatmofu.abs.server.SpeechAudioAssetStore;
import io.github.liquidcatmofu.abs.speech.ManualProductionStatus;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKey;
import io.github.liquidcatmofu.abs.speech.SpeechAssetOrigin;
import io.github.liquidcatmofu.abs.speech.SpeechAssetStatus;
import io.github.liquidcatmofu.abs.speech.SpeechCatalog;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogEntry;
import io.github.liquidcatmofu.abs.speech.SpeechGranularity;
import io.github.liquidcatmofu.abs.speech.VoiceProfileId;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LibraryCacheMaintenanceTest {
    @TempDir
    Path tempDir;

    @AfterEach
    void stopMaintenance() {
        LibraryCacheMaintenance.stop();
    }

    @Test
    void removesOnlyOldUnreferencedRootOggFiles() throws Exception {
        Path referenced = Files.write(tempDir.resolve("referenced.ogg"), new byte[] {1});
        Path orphan = Files.write(tempDir.resolve("orphan.ogg"), new byte[] {2});
        Path recent = Files.write(tempDir.resolve("recent.ogg"), new byte[] {3});
        Path nested = Files.createDirectories(tempDir.resolve("tts-command-cache")).resolve("nested.ogg");
        Files.write(nested, new byte[] {4});

        long cutoff = System.currentTimeMillis();
        FileTime old = FileTime.fromMillis(cutoff - 1_000);
        Files.setLastModifiedTime(referenced, old);
        Files.setLastModifiedTime(orphan, old);
        Files.setLastModifiedTime(recent, FileTime.fromMillis(cutoff));

        int removed = LibraryCacheMaintenance.removeOrphanRootOgg(
                tempDir, Set.of(referenced.toAbsolutePath().normalize()), cutoff);

        assertEquals(1, removed);
        assertTrue(Files.exists(referenced));
        assertFalse(Files.exists(orphan));
        assertTrue(Files.exists(recent));
        assertTrue(Files.exists(nested));
    }

    @Test
    void startAndStopAreIdempotentAndRestartable() throws Exception {
        ABSLibrary.init(tempDir);
        ServerAudioCache.init(tempDir);

        LibraryCacheMaintenance.start();
        LibraryCacheMaintenance.start();
        assertTrue(LibraryCacheMaintenance.isRunning());

        LibraryCacheMaintenance.stop();
        LibraryCacheMaintenance.stop();
        assertFalse(LibraryCacheMaintenance.isRunning());

        LibraryCacheMaintenance.start();
        assertTrue(LibraryCacheMaintenance.isRunning());
    }

    @Test
    void speechGcKeepsCatalogReferencesAndRecentRegistrations() throws Exception {
        SpeechAudioAssetStore.init(tempDir);
        SpeechCatalog.init(tempDir);
        String referencedHash = "a".repeat(64);
        String orphanHash = "b".repeat(64);
        String recentHash = "c".repeat(64);
        Path speechRoot = SpeechAudioAssetStore.getDirectory();
        Path referenced = Files.write(speechRoot.resolve(referencedHash + ".ogg"), new byte[] {1});
        Path orphan = Files.write(speechRoot.resolve(orphanHash + ".ogg"), new byte[] {2});
        Path recent = Files.write(speechRoot.resolve(recentHash + ".ogg"), new byte[] {3});
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                "public:station:1", 1, 1);
        SpeechCatalog.commit(List.of(new SpeechCatalogEntry(key, "abs-speech:sha256:" + referencedHash,
                referencedHash, SpeechGranularity.PHRASE, SpeechAssetStatus.APPROVED,
                SpeechAssetOrigin.MANUAL_IMPORT, Optional.of(ManualProductionStatus.IMPORTED),
                Instant.EPOCH, Map.of())));
        long cutoff = System.currentTimeMillis();
        FileTime old = FileTime.fromMillis(cutoff - 1_000);
        Files.setLastModifiedTime(referenced, old);
        Files.setLastModifiedTime(orphan, old);
        Files.setLastModifiedTime(recent, FileTime.fromMillis(cutoff));

        assertEquals(1, LibraryCacheMaintenance.removeOrphanSpeechOgg(cutoff));
        assertTrue(Files.exists(referenced));
        assertFalse(Files.exists(orphan));
        assertTrue(Files.exists(recent));
    }
}
