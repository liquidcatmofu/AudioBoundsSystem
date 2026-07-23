package io.github.liquidcatmofu.abs.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfmpegTranscoderTest {
    @TempDir
    Path tempDir;

    @Test
    void requestsBitExactOggMuxingForStableContentHashes() {
        List<String> command = FfmpegTranscoder.buildCommand(
                "ffmpeg-custom", Path.of("input.wav"), Path.of("output.ogg"));

        assertEquals(List.of(
                "ffmpeg-custom", "-y",
                "-i", "input.wav",
                "-vn",
                "-c:a", "libvorbis",
                "-q:a", "4",
                "-fflags", "+bitexact",
                "output.ogg"
        ), command);
    }

    @Test
    void reportsTheConfiguredExecutableWhenFfmpegCannotStart() {
        String missingExecutable = tempDir.resolve("missing-ffmpeg").toString();

        IOException error = assertThrows(IOException.class,
                () -> FfmpegTranscoder.toOgg(new byte[] { 1, 2, 3 }, "wav", missingExecutable));

        assertTrue(error.getMessage().contains(missingExecutable));
        assertTrue(error.getMessage().contains("exists and is executable"));
    }
}
