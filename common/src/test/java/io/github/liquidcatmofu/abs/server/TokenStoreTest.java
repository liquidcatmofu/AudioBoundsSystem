package io.github.liquidcatmofu.abs.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenStoreTest {
    private static final UUID PLAYER = UUID.fromString("12345678-1234-5678-1234-567812345678");
    private static final UUID OTHER_PLAYER = UUID.fromString("87654321-4321-8765-4321-876543218765");

    private static UUID generate(Path file, UUID player, long now) {
        return TokenStore.generate(new TokenStore.Grant(file, net.minecraft.core.BlockPos.ZERO, 1L, "hash"), player, now);
    }

    private static Optional<Path> consume(UUID token, UUID player, long now) {
        return TokenStore.claim(token, player, now).map(TokenStore.Grant::file);
    }

    @Test void grantRemainsBoundToTheOriginalSessionAndHash() {
        var session = SpeakerPlaybackSession.start("lib:folder/tts/one", Path.of("one.ogg"), "hash", 80, 0, 0, "", "");
        var pos = new net.minecraft.core.BlockPos(1, 2, 3);
        UUID token = TokenStore.generate(pos, session, PLAYER);
        assertEquals(new TokenStore.Grant(session.path(), pos, session.id(), session.hash()),
                TokenStore.claim(token, PLAYER, System.currentTimeMillis()).orElseThrow());
    }

    @AfterEach
    void clearTokens() {
        TokenStore.clear();
    }

    @Test
    void tokenCanBeConsumedOnlyOnce() {
        Path audio = Path.of("audio.ogg");
        UUID token = generate(audio, PLAYER, 1_000L);

        assertEquals(Optional.of(audio), consume(token, PLAYER, 1_001L));
        assertEquals(Optional.empty(), consume(token, PLAYER, 1_002L));
    }

    @Test
    void tokenExpiresAfterSixtySeconds() {
        Path audio = Path.of("audio.ogg");
        UUID validAtBoundary = generate(audio, PLAYER, 1_000L);
        UUID expired = generate(audio, PLAYER, 1_000L);

        assertEquals(Optional.of(audio), consume(validAtBoundary, PLAYER, 1_000L + TokenStore.EXPIRY_MS));
        assertEquals(Optional.empty(), consume(expired, PLAYER, 1_001L + TokenStore.EXPIRY_MS));
    }

    @Test
    void clearRevokesOutstandingTokens() {
        UUID token = generate(Path.of("audio.ogg"), PLAYER, 1_000L);

        TokenStore.clear();

        assertEquals(Optional.empty(), consume(token, PLAYER, 1_001L));
        assertEquals(Optional.empty(), consume(null, PLAYER, 1_001L));
    }

    @Test
    void cacheHitDiscardRevokesOutstandingToken() {
        UUID token = generate(Path.of("cached.ogg"), PLAYER, 1_000L);

        TokenStore.discard(token, PLAYER);

        assertEquals(Optional.empty(), consume(token, PLAYER, 1_001L));
    }

    @Test
    void otherPlayerCannotConsumeOrDiscardToken() {
        Path audio = Path.of("private.ogg");
        UUID token = generate(audio, PLAYER, 1_000L);

        assertEquals(Optional.empty(), consume(token, OTHER_PLAYER, 1_001L));
        TokenStore.discard(token, OTHER_PLAYER);

        assertEquals(Optional.of(audio), consume(token, PLAYER, 1_002L));
    }

    @Test
    void disconnectRevokesOnlyThePlayersOutstandingTokens() {
        UUID playerToken = generate(Path.of("player.ogg"), PLAYER, 1_000L);
        UUID otherToken = generate(Path.of("other.ogg"), OTHER_PLAYER, 1_000L);

        TokenStore.discardAll(PLAYER);

        assertEquals(Optional.empty(), consume(playerToken, PLAYER, 1_001L));
        assertEquals(Optional.of(Path.of("other.ogg")),
                consume(otherToken, OTHER_PLAYER, 1_001L));
    }

    @Test
    void concurrentConsumersCannotBothClaimToken() throws Exception {
        UUID token = generate(Path.of("audio.ogg"), PLAYER, 1_000L);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Optional<Path>> first = executor.submit(() -> {
                start.await();
                return consume(token, PLAYER, 1_001L);
            });
            Future<Optional<Path>> second = executor.submit(() -> {
                start.await();
                return consume(token, PLAYER, 1_001L);
            });

            start.countDown();
            long successfulConsumers = java.util.stream.Stream.of(first.get(), second.get())
                    .filter(Optional::isPresent)
                    .count();
            assertEquals(1L, successfulConsumers);
            assertTrue(first.get().isEmpty() || second.get().isEmpty());
        } finally {
            executor.shutdownNow();
        }
    }
}
