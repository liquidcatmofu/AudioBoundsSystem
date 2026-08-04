package io.github.liquidcatmofu.abs.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.RandomAccessFile;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class SpeechAudioAssetStoreTest {
    @TempDir
    Path tempDir;

    @Test
    void registersIdenticalOggAsOneImmutableContentAddressedAsset() throws Exception {
        SpeechAudioAssetStore.init(tempDir);
        byte[] ogg = oggFixture(48_000, 24_000);

        var first = SpeechAudioAssetStore.register(ogg);
        var second = SpeechAudioAssetStore.register(ogg);

        assertEquals(first, second);
        assertEquals(500L, first.duration().toMillis());
        Path resolved = SpeechAudioAssetStore.resolve(first.audioAssetId()).orElseThrow();
        assertArrayEquals(ogg, Files.readAllBytes(resolved));
        assertTrue(resolved.startsWith(tempDir.resolve("abs_cache").resolve("speech")));
    }

    @Test
    void resolveRejectsEmptyAndOversizedFilesEvenWithValidAssetIds() throws Exception {
        SpeechAudioAssetStore.init(tempDir);
        String emptyHash = "a".repeat(64);
        String oversizedHash = "b".repeat(64);
        Path root = SpeechAudioAssetStore.getDirectory();
        Files.createFile(root.resolve(emptyHash + ".ogg"));
        try (RandomAccessFile file = new RandomAccessFile(root.resolve(oversizedHash + ".ogg").toFile(), "rw")) {
            file.setLength(64L * 1024L * 1024L + 1);
        }

        assertFalse(SpeechAudioAssetStore.resolve("abs-speech:sha256:" + emptyHash).isPresent());
        assertFalse(SpeechAudioAssetStore.resolve("abs-speech:sha256:" + oversizedHash).isPresent());
    }

    private static byte[] oggFixture(int sampleRate, long granulePosition) {
        byte[] packet = new byte[16];
        packet[0] = 1;
        byte[] signature = "vorbis".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(signature, 0, packet, 1, signature.length);
        writeLittleEndianInt(packet, 12, sampleRate);

        byte[] page = new byte[28 + packet.length];
        page[0] = 'O';
        page[1] = 'g';
        page[2] = 'g';
        page[3] = 'S';
        writeLittleEndianLong(page, 6, granulePosition);
        page[26] = 1;
        page[27] = (byte) packet.length;
        System.arraycopy(packet, 0, page, 28, packet.length);
        return page;
    }

    private static void writeLittleEndianInt(byte[] data, int offset, int value) {
        for (int i = 0; i < Integer.BYTES; i++) data[offset + i] = (byte) (value >>> (i * 8));
    }

    private static void writeLittleEndianLong(byte[] data, int offset, long value) {
        for (int i = 0; i < Long.BYTES; i++) data[offset + i] = (byte) (value >>> (i * 8));
    }
}
