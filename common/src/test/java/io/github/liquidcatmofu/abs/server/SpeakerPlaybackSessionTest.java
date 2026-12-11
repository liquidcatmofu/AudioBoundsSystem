package io.github.liquidcatmofu.abs.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SpeakerPlaybackSessionTest {
    @Test
    void synchronizationUsesStartMetadataAndRemainingSubtitleTime() {
        Path delivery = Path.of("controller-track.ogg");
        var playback = SpeakerPlaybackSession.start("controller-track", delivery, "hash", 200,
                80, 1_000_000_000L, "title", "subtitle");
        UUID token = UUID.randomUUID();
        var late = playback.packet(BlockPos.ZERO, token, playback.offsetMillis(2_025_000_000L));
        assertEquals(delivery, playback.path());
        assertEquals(280, playback.endsAtTick());
        assertEquals(token, late.token());
        assertEquals("hash", late.contentHash());
        assertEquals("title", late.trackTitle());
        assertEquals("subtitle", late.subtitle());
        assertEquals(1025, late.playbackOffsetMillis());
        assertEquals(179, late.subtitleDurationTicks());
    }
}
