package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.audio.OggAudioDuration;
import io.github.liquidcatmofu.abs.io.AtomicFiles;
import io.github.liquidcatmofu.abs.server.AudioTransferService;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;

/** Private staging file, unique playback generation and metadata-last publication. */
record PreparedMedia(Path staging, String fileName, String hash, long duration, String verification) implements AutoCloseable {
    static PreparedMedia stage(String id, byte[] ogg) throws IOException {
        AudioContent.requireOgg(ogg);
        if (ogg.length > AudioTransferService.MAX_AUDIO_BYTES) throw new IOException("Audio exceeds transfer limit");
        long ticks = OggAudioDuration.readDurationTicks(ogg);
        String hash = AudioContent.sha256(ogg);
        Path temp = Files.createTempFile(ServerAudioCache.getDirectory(), ".abs-", ".tmp");
        try {
            AtomicFiles.write(temp, ogg);
            String file = id + "-" + hash.substring(0, 16) + "-" + UUID.randomUUID() + ".ogg";
            String stamp = verification(temp, file, hash, ticks);
            if (stamp == null || !AudioContent.isSha256(hash) || Files.size(temp) != ogg.length)
                throw new IOException("Unverifiable audio generation");
            return new PreparedMedia(temp, file, hash, ticks, stamp);
        } catch (IOException | RuntimeException failed) {
            Files.deleteIfExists(temp);
            throw failed;
        }
    }

    // ABS owns both stores. This detects stale/mixed metadata, not a malicious filesystem writer.
    private static String verification(Path path, String file, String hash, long ticks) throws IOException {
        var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attrs.isRegularFile() || ticks < 1 || ticks > Integer.MAX_VALUE || attrs.size() < 4
                || attrs.size() > AudioTransferService.MAX_AUDIO_BYTES) return null;
        return "v1:" + attrs.size() + ":" + attrs.lastModifiedTime().toMillis() + ":" + hash + ":" + ticks + ":" + file;
    }

    static boolean verified(Path path, String hash, long ticks, String stamp) {
        if (stamp == null || !AudioContent.isSha256(hash)) return false;
        try {
            return stamp.equals(verification(path, path.getFileName().toString(), hash, ticks))
                    && AudioContent.hasOggHeader(path);
        } catch (IOException unavailable) {
            return false;
        }
    }

    void publish(Path metadata, String json) throws IOException {
        Path playable = staging.resolveSibling(fileName);
        Files.move(staging, playable);
        try {
            if (!verified(playable, hash, duration, verification))
                throw new IOException("Published audio generation differs from staging");
            AtomicFiles.writeString(metadata, json, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            Files.deleteIfExists(playable);
            throw failure;
        }
    }

    @Override public void close() throws IOException { Files.deleteIfExists(staging); }
}
