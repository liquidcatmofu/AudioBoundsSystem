package io.github.liquidcatmofu.abs.client.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlaybackSequenceTest {
    @Test
    void completionMustBelongToTheLatestDownloadEvenOnReturningToTheSameLevel() {
        Object original = new Object(), replacement = new Object(), overworld = new Object(), nether = new Object();
        assertFalse(PlaybackSequence.acceptsCompletion(original, original, overworld, nether));
        assertFalse(PlaybackSequence.acceptsCompletion(original, replacement, overworld, overworld));
        assertFalse(PlaybackSequence.acceptsCompletion(original, null, overworld, overworld));
        assertTrue(PlaybackSequence.acceptsCompletion(replacement, replacement, overworld, overworld));
    }
    @Test
    void delayedMessagesFromFirstVisitCannotAffectReturnToSamePosition() {
        var sequence = new PlaybackSequence<String>();
        sequence.begin(1);
        assertTrue(sequence.start(1, "same-position", 10));
        sequence.clear();
        assertFalse(sequence.start(1, "same-position", 11));
        sequence.begin(2);
        assertTrue(sequence.start(2, "same-position", 20));
        sequence.begin(3);
        assertTrue(sequence.start(3, "same-position", 10)); // Same server session, fresh visit.
        assertFalse(sequence.stop(1, "same-position", 10));
        assertFalse(sequence.start(2, "same-position", 20));
        assertTrue(sequence.stop(3, "same-position", 10));
    }

    @Test
    void repeatsAndStopsFromSupersededSessionsDoNotResetPlayback() {
        var sequence = new PlaybackSequence<String>();
        sequence.begin(1);
        assertTrue(sequence.start(1, "speaker", 10));
        assertFalse(sequence.start(1, "speaker", 10));
        assertTrue(sequence.start(1, "speaker", 11));
        assertFalse(sequence.stop(1, "speaker", 10));
        assertTrue(sequence.stop(1, "speaker", 11));
        assertFalse(sequence.start(1, "speaker", 11));
    }
}
