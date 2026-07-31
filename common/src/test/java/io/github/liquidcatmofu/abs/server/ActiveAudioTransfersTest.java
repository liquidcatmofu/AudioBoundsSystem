package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.client.audio.AudioTransferRetryPolicy;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static io.github.liquidcatmofu.abs.server.ActiveAudioTransfers.StartResult.BUSY;
import static io.github.liquidcatmofu.abs.server.ActiveAudioTransfers.StartResult.DUPLICATE;
import static io.github.liquidcatmofu.abs.server.ActiveAudioTransfers.StartResult.STARTED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActiveAudioTransfersTest {
    @Test
    void disconnectCancelsTransfersAndImmediatelyReleasesCapacity() {
        ActiveAudioTransfers transfers = new ActiveAudioTransfers(2, 2);
        UUID disconnected = UUID.randomUUID();
        UUID connected = UUID.randomUUID();
        UUID firstToken = UUID.randomUUID();
        UUID secondToken = UUID.randomUUID();

        assertEquals(STARTED, transfers.start(firstToken, disconnected));
        assertEquals(STARTED, transfers.start(secondToken, connected));
        assertEquals(BUSY, transfers.start(UUID.randomUUID(), UUID.randomUUID()));

        transfers.disconnect(disconnected);

        assertFalse(transfers.isActive(firstToken, disconnected));
        assertTrue(transfers.isActive(secondToken, connected));
        assertEquals(STARTED, transfers.start(UUID.randomUUID(), UUID.randomUUID()));
    }

    @Test
    void scheduledBatchCannotResumeAfterItsPlayerDisconnected() {
        ActiveAudioTransfers transfers = new ActiveAudioTransfers(1, 1);
        UUID player = UUID.randomUUID();
        UUID interruptedToken = UUID.randomUUID();

        assertEquals(STARTED, transfers.start(interruptedToken, player));
        transfers.disconnect(player);

        assertFalse(transfers.isActive(interruptedToken, player));
        transfers.finish(interruptedToken, player);
        assertEquals(STARTED, transfers.start(UUID.randomUUID(), player));
    }

    @Test
    void rejectsDuplicateTokenWithoutConsumingAnotherSlot() {
        ActiveAudioTransfers transfers = new ActiveAudioTransfers(2, 2);
        UUID player = UUID.randomUUID();
        UUID token = UUID.randomUUID();

        assertEquals(STARTED, transfers.start(token, player));
        assertEquals(DUPLICATE, transfers.start(token, player));
        assertEquals(STARTED, transfers.start(UUID.randomUUID(), player));
    }

    @Test
    void busyTransferRetriesAndStartsAfterCapacityIsReleased() {
        ActiveAudioTransfers transfers = new ActiveAudioTransfers(2, 2);
        UUID player = UUID.randomUUID();
        UUID firstToken = UUID.randomUUID();
        UUID secondToken = UUID.randomUUID();
        UUID waitingToken = UUID.randomUUID();

        assertEquals(STARTED, transfers.start(firstToken, player));
        assertEquals(STARTED, transfers.start(secondToken, player));

        ActiveAudioTransfers.StartResult result = transfers.start(waitingToken, player);
        assertEquals(BUSY, result);
        assertTrue(AudioTransferRetryPolicy.shouldRetry(result.retryable(), 1));

        transfers.finish(firstToken, player);

        assertEquals(STARTED, transfers.start(waitingToken, player));
        assertTrue(transfers.isActive(waitingToken, player));
    }

    @Test
    void persistentBusyStopsAtTheRetryLimit() {
        ActiveAudioTransfers transfers = new ActiveAudioTransfers(1, 1);
        UUID activePlayer = UUID.randomUUID();
        UUID waitingPlayer = UUID.randomUUID();
        UUID waitingToken = UUID.randomUUID();
        assertEquals(STARTED, transfers.start(UUID.randomUUID(), activePlayer));

        int attempts = 0;
        ActiveAudioTransfers.StartResult result;
        do {
            attempts++;
            result = transfers.start(waitingToken, waitingPlayer);
        } while (result == BUSY
                && AudioTransferRetryPolicy.shouldRetry(result.retryable(), attempts));

        assertEquals(AudioTransferRetryPolicy.MAX_ATTEMPTS, attempts);
        assertEquals(BUSY, result);
        assertFalse(transfers.isActive(waitingToken, waitingPlayer));
    }

    @Test
    void duplicateTransferIsNotRetryable() {
        ActiveAudioTransfers transfers = new ActiveAudioTransfers(2, 2);
        UUID player = UUID.randomUUID();
        UUID token = UUID.randomUUID();
        assertEquals(STARTED, transfers.start(token, player));

        ActiveAudioTransfers.StartResult duplicate = transfers.start(token, player);

        assertEquals(DUPLICATE, duplicate);
        assertFalse(AudioTransferRetryPolicy.shouldRetry(duplicate.retryable(), 1));
    }
}
