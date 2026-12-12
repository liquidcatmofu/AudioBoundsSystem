package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.audio.OggAudioDuration;
import io.github.liquidcatmofu.abs.io.AtomicFiles;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Private staging file, unique playback generation and metadata-last publication. */
record PreparedMedia(Path staging, String fileName, String hash, long duration) implements AutoCloseable {
    static PreparedMedia stage(String id, byte[] ogg) throws IOException {
        AudioContent.requireOgg(ogg);
        String hash = AudioContent.sha256(ogg);
        Path temp = Files.createTempFile(ServerAudioCache.getDirectory(), ".abs-", ".tmp");
        try {
            AtomicFiles.write(temp, ogg);
            long ticks;
            try {
                ticks = OggAudioDuration.readDurationTicks(temp);
            } catch (IOException missingDuration) {
                ticks = 0;
            }
            return new PreparedMedia(temp, id + "-" + hash.substring(0, 16) + "-" + UUID.randomUUID() + ".ogg",
                    hash, ticks);
        } catch (IOException | RuntimeException failed) {
            Files.deleteIfExists(temp);
            throw failed;
        }
    }

    void publish(Path metadata, String json) throws IOException {
        Path playable = staging.resolveSibling(fileName);
        Files.move(staging, playable);
        try {
            AtomicFiles.writeString(metadata, json, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            Files.deleteIfExists(playable);
            throw failure;
        }
    }

    @Override public void close() throws IOException { Files.deleteIfExists(staging); }
}
