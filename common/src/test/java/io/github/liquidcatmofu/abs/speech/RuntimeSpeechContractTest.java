package io.github.liquidcatmofu.abs.speech;

import io.github.liquidcatmofu.abs.authorization.SpeechAccessHandle;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeSpeechContractTest {
    @Test
    void normalizesSpokenContentToNfcWithoutMergingDisplayAndReading() {
        SpokenContent content = new SpokenContent(
                "日本橋", "ニホンハ\u3099シ", Locale.JAPAN,
                List.of(new PronunciationHint("日本橋", "ニホンバシ", Map.of())));

        assertEquals("日本橋", content.displayText());
        assertEquals("ニホンバシ", content.spokenText());
        assertEquals(1, content.pronunciationHints().size());
    }

    @Test
    void cachePoliciesExposeIndependentReadAndWriteBehavior() {
        assertTrue(CachePolicy.USE_OR_CREATE.readsCache());
        assertTrue(CachePolicy.USE_OR_CREATE.writesCache());
        assertTrue(CachePolicy.CACHE_ONLY.readsCache());
        assertFalse(CachePolicy.CACHE_ONLY.writesCache());
        assertFalse(CachePolicy.BYPASS_READ.readsCache());
        assertTrue(CachePolicy.BYPASS_READ.writesCache());
        assertTrue(CachePolicy.BYPASS_WRITE.readsCache());
        assertFalse(CachePolicy.BYPASS_WRITE.writesCache());
        assertFalse(CachePolicy.NO_CACHE.readsCache());
        assertFalse(CachePolicy.NO_CACHE.writesCache());
    }

    @Test
    void rejectsContradictoryResolutionPolicies() {
        assertThrows(IllegalArgumentException.class, () -> new ResolutionPolicy(
                EnumSet.of(SpeechResolutionMethod.LIVE_DYNAMIC_SYNTHESIS),
                false, false, false, false, false, 1));
        assertThrows(IllegalArgumentException.class, () -> new ResolutionPolicy(
                EnumSet.of(SpeechResolutionMethod.SUBTITLE_ONLY),
                false, false, false, false, false, 1));
        assertThrows(IllegalArgumentException.class, () -> new ResolutionPolicy(
                EnumSet.of(SpeechResolutionMethod.UNAVAILABLE),
                false, false, false, false, false, 0));
    }

    @Test
    void enforcesOptionalSpeechResultInvariants() {
        Instant now = Instant.parse("2026-08-04T00:00:00Z");
        PreparedSpeech subtitles = new PreparedSpeech(
                List.of(), Duration.ZERO,
                new SubtitleTrack(Locale.JAPAN, List.of(
                        new SubtitleCue(Duration.ZERO, Duration.ZERO, "字幕"))),
                new SpeechProvenance(
                        SpeechResolutionMethod.SUBTITLE_ONLY, "", false, now, Map.of()));

        SpeechResolutionResult subtitleResult = new SpeechResolutionResult(
                SpeechResolutionMethod.SUBTITLE_ONLY, Optional.of(subtitles), List.of(), true, now);
        assertTrue(subtitleResult.speech().isPresent());

        SpeechResolutionResult unavailable = new SpeechResolutionResult(
                SpeechResolutionMethod.UNAVAILABLE, Optional.empty(), List.of(), false, now);
        assertTrue(unavailable.speech().isEmpty());

        assertThrows(IllegalArgumentException.class, () -> new SpeechResolutionResult(
                SpeechResolutionMethod.UNAVAILABLE, Optional.of(subtitles), List.of(), false, now));
        assertThrows(IllegalArgumentException.class, () -> new SpeechResolutionResult(
                SpeechResolutionMethod.LIVE_DYNAMIC_SYNTHESIS, Optional.empty(), List.of(), false, now));
    }

    @Test
    void registryRejectsAccidentalServiceReplacementAndClearsByIdentity() {
        RuntimeTtsService first = stubService();
        RuntimeTtsService second = stubService();
        try {
            RuntimeTtsServiceRegistry.set(first);
            assertEquals(first, RuntimeTtsServiceRegistry.get().orElseThrow());
            assertThrows(IllegalStateException.class, () -> RuntimeTtsServiceRegistry.set(second));
            RuntimeTtsServiceRegistry.clear(second);
            assertEquals(first, RuntimeTtsServiceRegistry.get().orElseThrow());
        } finally {
            RuntimeTtsServiceRegistry.clear(first);
        }
        assertTrue(RuntimeTtsServiceRegistry.get().isEmpty());
    }

    private RuntimeTtsService stubService() {
        return new RuntimeTtsService() {
            @Override
            public CompletableFuture<SpeechResolutionResult> prepare(
                    SpeechAccessHandle access, SpeechRequest request) {
                return CompletableFuture.failedFuture(new UnsupportedOperationException());
            }

            @Override
            public SpeechAvailability checkAvailability(SpeechAccessHandle access, SpeechRequest request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void cancel(SpeechAccessHandle access, SpeechRequestId requestId) {
            }
        };
    }
}
