package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.audio.AudioContent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioTransferServiceLifecycleTest {
    private static UUID token(Path file, UUID player) {
        var session = SpeakerPlaybackSession.start("ref", file, "hash", 80, 0, 0, "", "");
        return TokenStore.generate(net.minecraft.core.BlockPos.ZERO, session, player);
    }

    @Test void transferRejectsSameSizeCorruptionWithUnchangedHeaderAndTimestamp(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("generation.ogg");
        byte[] ogg = {'O','g','g','S',1};
        Files.write(file, ogg);
        var modified = Files.getLastModifiedTime(file);
        var hash = AudioContent.sha256(ogg);
        assertArrayEquals(ogg, AudioTransferService.readAudio(file, hash));
        ogg[4]++;
        Files.write(file, ogg);
        Files.setLastModifiedTime(file, modified);
        assertThrows(IOException.class, () -> AudioTransferService.readAudio(file, hash));
    }

    @AfterEach
    void stopService() {
        AudioTransferService.stop();
    }

    @Test
    void startAndStopAreIdempotentAndServiceCanRestart() {
        assertFalse(AudioTransferService.isRunning());

        AudioTransferService.start();
        AudioTransferService.start();
        assertTrue(AudioTransferService.isRunning());

        AudioTransferService.stop();
        AudioTransferService.stop();
        assertFalse(AudioTransferService.isRunning());

        AudioTransferService.start();
        assertTrue(AudioTransferService.isRunning());
    }

    @Test
    void stoppingServiceRevokesOutstandingTransferTokens() {
        AudioTransferService.start();
        UUID player = UUID.randomUUID();
        UUID token = token(Path.of("audio.ogg"), player);

        AudioTransferService.stop();

        assertTrue(TokenStore.claim(token, player, System.currentTimeMillis()).isEmpty());
    }

    @Test
    void disconnectingPlayerRevokesOnlyTheirOutstandingTokens() {
        AudioTransferService.start();
        UUID disconnected = UUID.randomUUID();
        UUID connected = UUID.randomUUID();
        UUID disconnectedToken = token(Path.of("left.ogg"), disconnected);
        UUID connectedToken = token(Path.of("stayed.ogg"), connected);

        AudioTransferService.playerDisconnected(disconnected);

        assertTrue(TokenStore.claim(disconnectedToken, disconnected, System.currentTimeMillis()).isEmpty());
        assertTrue(TokenStore.claim(connectedToken, connected, System.currentTimeMillis()).isPresent());
    }
}
