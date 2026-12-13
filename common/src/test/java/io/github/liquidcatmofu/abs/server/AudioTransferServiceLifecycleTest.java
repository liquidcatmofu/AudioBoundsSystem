package io.github.liquidcatmofu.abs.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioTransferServiceLifecycleTest {
    private static UUID token(Path file, UUID player) {
        var session = SpeakerPlaybackSession.start("ref", file, "hash", 80, 0, 0, "", "");
        return TokenStore.generate(net.minecraft.core.BlockPos.ZERO, session, player);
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
