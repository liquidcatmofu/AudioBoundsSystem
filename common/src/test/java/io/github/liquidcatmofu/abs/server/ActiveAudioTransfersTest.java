package io.github.liquidcatmofu.abs.server;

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
}
