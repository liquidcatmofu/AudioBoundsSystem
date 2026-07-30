package io.github.liquidcatmofu.abs.server.web;

import io.github.liquidcatmofu.abs.ttsbridge.TTSSynthesisException;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LibraryApiHandlerSynthesisErrorTest {
    @Test
    void mapsTranscodeFailuresToAnActionableWebError() throws Exception {
        MemoryHttpExchange exchange = new MemoryHttpExchange(
                "POST", URI.create("/api/library/folder/tts"), new byte[0]);
        TTSSynthesisException error = new TTSSynthesisException(
                TTSSynthesisException.Kind.TRANSCODE, "FFmpeg conversion failed", null);

        LibraryApiHandler.sendSynthesisError(exchange, error);

        assertEquals(502, exchange.getResponseCode());
        String body = new String(exchange.responseBytes(), StandardCharsets.UTF_8);
        assertTrue(body.contains("abs-tts.toml"));
        assertTrue(body.contains("ffmpeg.path"));
    }
}
