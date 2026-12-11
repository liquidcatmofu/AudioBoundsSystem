package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.client.audio.PlaybackSequence;
import io.github.liquidcatmofu.abs.network.PlaybackScope;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpeakerPlaybackReadinessTest {
    @Test
    void firstEligibleStartAfterExpiryMustOpenANewScope() {
        var nether = new ResourceLocation("minecraft", "the_nether");
        var scope = new PlaybackScope(3, nether);
        var gate = new SpeakerPlaybackDelivery.State(scope, true, 400);
        assertEquals(SpeakerPlaybackDelivery.StartRoute.WAIT, gate.routeStart(nether, 400));
        assertFalse(gate.accept(scope, nether, 401));
        assertEquals(SpeakerPlaybackDelivery.StartRoute.RENEW, gate.routeStart(nether, 401));
    }

    @Test
    void renewedScopeCatchesUpOnceAndRejectsMessagesFromTheExpiredGeneration() {
        var overworld = new ResourceLocation("minecraft", "overworld");
        var nether = new ResourceLocation("minecraft", "the_nether");
        var expired = new PlaybackScope(3, nether);
        var renewed = new PlaybackScope(4, nether);
        var gate = new SpeakerPlaybackDelivery.State(expired, true, 400);
        assertEquals(SpeakerPlaybackDelivery.StartRoute.WAIT, gate.routeStart(overworld, 401));
        assertEquals(SpeakerPlaybackDelivery.StartRoute.RENEW, gate.routeStart(nether, 401));

        gate = new SpeakerPlaybackDelivery.State(renewed, true, 601);
        assertEquals(SpeakerPlaybackDelivery.StartRoute.WAIT, gate.routeStart(nether, 401));
        assertFalse(gate.accept(expired, nether, 402));
        assertFalse(gate.accept(new PlaybackScope(5, nether), nether, 402));
        assertFalse(gate.accept(new PlaybackScope(4, overworld), nether, 402));
        assertFalse(gate.accept(renewed, overworld, 402));
        assertTrue(gate.accept(renewed, nether, 402));
        assertFalse(gate.accept(renewed, nether, 403));
        assertEquals(SpeakerPlaybackDelivery.StartRoute.SEND, gate.routeStart(nether, 602));

        var client = new PlaybackSequence<String>();
        client.begin(renewed.generation());
        assertFalse(client.start(expired.generation(), "speaker", 10));
        assertTrue(client.start(renewed.generation(), "speaker", 10));
        assertFalse(client.start(renewed.generation(), "speaker", 10));
        assertFalse(client.stop(expired.generation(), "speaker", 10));
        assertTrue(client.stop(renewed.generation(), "speaker", 10));
    }

    @Test
    void onlyFirstMatchingUnexpiredAcknowledgementCanOpenDelivery() {
        var overworld = new ResourceLocation("minecraft", "overworld");
        var nether = new ResourceLocation("minecraft", "the_nether");
        var current = new PlaybackScope(3, overworld);
        var gate = new SpeakerPlaybackDelivery.State(current, true, 400);
        assertFalse(gate.accept(new PlaybackScope(1, overworld), overworld, 300));
        assertFalse(gate.accept(current, nether, 300));
        assertFalse(gate.accept(current, overworld, 401));
        assertTrue(gate.accept(current, overworld, 400));
        assertFalse(gate.accept(current, overworld, 400));
    }
}
