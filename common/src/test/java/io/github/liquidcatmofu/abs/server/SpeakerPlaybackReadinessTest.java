package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.network.PlaybackScope;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpeakerPlaybackReadinessTest {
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
