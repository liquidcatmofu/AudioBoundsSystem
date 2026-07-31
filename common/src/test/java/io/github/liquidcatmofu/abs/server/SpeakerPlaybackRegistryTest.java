package io.github.liquidcatmofu.abs.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SpeakerPlaybackRegistryTest {
    @Test
    void tracksActiveSpeakersByDimensionAndRemovesEmptySets() {
        SpeakerPlaybackRegistry<String> registry = new SpeakerPlaybackRegistry<>();
        BlockPos first = new BlockPos(1, 2, 3);
        BlockPos second = new BlockPos(4, 5, 6);

        registry.track("overworld", first);
        registry.track("overworld", second);
        registry.track("nether", first);
        registry.track("overworld", first);

        assertEquals(2, registry.trackedCount("overworld"));
        assertEquals(1, registry.trackedCount("nether"));

        registry.untrack("overworld", first);
        registry.untrack("overworld", second);

        assertEquals(0, registry.trackedCount("overworld"));
        assertEquals(1, registry.trackedCount("nether"));
    }

    @Test
    void clearRemovesPlaybackStateAcrossServerRestarts() {
        SpeakerPlaybackRegistry<String> registry = new SpeakerPlaybackRegistry<>();
        registry.track("overworld", new BlockPos(1, 2, 3));
        registry.track("nether", new BlockPos(4, 5, 6));

        registry.clear();

        assertEquals(0, registry.trackedCount("overworld"));
        assertEquals(0, registry.trackedCount("nether"));
    }
}
