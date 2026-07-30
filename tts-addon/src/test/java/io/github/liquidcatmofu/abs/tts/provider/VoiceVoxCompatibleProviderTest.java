package io.github.liquidcatmofu.abs.tts.provider;

import com.sun.net.httpserver.HttpServer;
import io.github.liquidcatmofu.abs.tts.config.TTSConfig;
import io.github.liquidcatmofu.abs.ttsbridge.TTSSynthesisException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertTimeout;

class VoiceVoxCompatibleProviderTest {
    @TempDir
    java.nio.file.Path tempDir;

    @AfterEach
    void restoreConfig() {
        TTSConfig.set(TTSConfig.DEFAULT);
    }

    @Test
    void acceptsAResponseAtTheLimit() throws Exception {
        byte[] response = "12345".getBytes(StandardCharsets.UTF_8);

        assertArrayEquals(response, VoiceVoxCompatibleProvider.readBytes(
                new ByteArrayInputStream(response), response.length, response.length, "test response"));
        assertEquals("12345", VoiceVoxCompatibleProvider.readString(
                new ByteArrayInputStream(response), -1, response.length, "test response"));
    }

    @Test
    void rejectsOversizedDeclaredAndStreamingResponses() {
        assertThrows(IOException.class, () -> VoiceVoxCompatibleProvider.readBytes(
                new ByteArrayInputStream(new byte[0]), 6, 5, "declared response"));
        assertThrows(IOException.class, () -> VoiceVoxCompatibleProvider.readBytes(
                new ByteArrayInputStream(new byte[6]), -1, 5, "streaming response"));
    }

    @Test
    void classifiesProviderHttpErrors() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/audio_query", exchange -> {
            byte[] body = "busy".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(429, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var provider = provider(server);
            TTSSynthesisException error = assertThrows(TTSSynthesisException.class,
                    () -> provider.synthesizeToOgg("test", "1", Map.of()));
            assertEquals(TTSSynthesisException.Kind.HTTP_ERROR, error.kind());
            assertEquals(429, error.providerStatus());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void classifiesInvalidAudioQueryJson() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/audio_query", exchange -> {
            byte[] body = "not-json".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            TTSSynthesisException error = assertThrows(TTSSynthesisException.class,
                    () -> provider(server).synthesizeToOgg("test", "1", Map.of()));
            assertEquals(TTSSynthesisException.Kind.INVALID_RESPONSE, error.kind());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void classifiesStoppedProviderAsUnavailable() throws Exception {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }
        var provider = new VoiceVoxCompatibleProvider(
                "stopped-provider", "Stopped", "http://127.0.0.1:" + unusedPort);

        TTSSynthesisException error = assertThrows(TTSSynthesisException.class,
                () -> provider.synthesizeToOgg("test", "1", Map.of()));

        assertEquals(TTSSynthesisException.Kind.UNAVAILABLE, error.kind());
    }

    @Test
    void boundsAnUnresponsiveProviderWithAClassifiedTimeout() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/audio_query", exchange -> {
            try {
                Thread.sleep(1_000);
                exchange.sendResponseHeaders(200, 0);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            var timeouts = new VoiceVoxCompatibleProvider.Timeouts(50, 50, 50, 50, 50);
            var provider = new VoiceVoxCompatibleProvider("timeout-provider", "Timeout", url, timeouts);

            TTSSynthesisException error = assertTimeout(Duration.ofSeconds(2),
                    () -> assertThrows(TTSSynthesisException.class,
                            () -> provider.synthesizeToOgg("test", "1", Map.of())));

            assertEquals(TTSSynthesisException.Kind.TIMEOUT, error.kind());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void classifiesAnInvalidFfmpegPathAsATranscodeFailure() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/audio_query", exchange -> {
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/synthesis", exchange -> {
            byte[] body = "RIFF-fake-wav".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String missingFfmpeg = tempDir.resolve("missing-ffmpeg").toString();
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            TTSConfig.set(new TTSConfig(missingFfmpeg,
                    Map.of("test-provider", url), TTSConfig.DEFAULT.cacheMaxBytes()));

            TTSSynthesisException error = assertThrows(TTSSynthesisException.class,
                    () -> new VoiceVoxCompatibleProvider("test-provider", "Test", url)
                            .synthesizeToOgg("test", "1", Map.of()));

            assertEquals(TTSSynthesisException.Kind.TRANSCODE, error.kind());
            assertTrue(error.getMessage().contains(missingFfmpeg));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void followsProviderUrlChangesWithoutRecreatingTheProvider() throws Exception {
        HttpServer first = versionServer(200);
        HttpServer second = versionServer(503);
        first.start();
        second.start();
        try {
            var provider = new VoiceVoxCompatibleProvider(
                    "test-provider", "Test", "http://127.0.0.1:1");
            TTSConfig.set(configFor(first));
            assertTrue(provider.isAvailable());

            TTSConfig.set(configFor(second));
            assertFalse(provider.isAvailable());
        } finally {
            first.stop(0);
            second.stop(0);
        }
    }

    private static HttpServer versionServer(int status) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/version", exchange -> {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        return server;
    }

    private static TTSConfig configFor(HttpServer server) {
        return new TTSConfig("ffmpeg",
                Map.of("test-provider", "http://127.0.0.1:" + server.getAddress().getPort()),
                TTSConfig.DEFAULT.cacheMaxBytes());
    }

    private static VoiceVoxCompatibleProvider provider(HttpServer server) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        return new VoiceVoxCompatibleProvider("test-provider", "Test", url);
    }
}
