package io.github.liquidcatmofu.abs.tts.runtime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpeechTimingMetricsTest {
    @TempDir
    Path tempDir;

    @AfterEach
    void resetMetrics() {
        SpeechTimingMetrics.clearForTests();
    }

    @Test
    void persistsAndReloadsStageSpecificExponentialMovingAverages() {
        SpeechTimingMetrics.init(tempDir);
        SpeechTimingMetrics.record(
                SpeechTimingStage.SYNTHESIS, "provider", "speaker", 10, Duration.ofMillis(100));
        SpeechTimingMetrics.record(
                SpeechTimingStage.SYNTHESIS, "provider", "speaker", 10, Duration.ofMillis(200));

        assertEquals(Duration.ofMillis(125), SpeechTimingMetrics.estimate(
                SpeechTimingStage.SYNTHESIS, "provider", "speaker", 10).orElseThrow());
        assertTrue(Files.isRegularFile(tempDir.resolve("abs_speech").resolve("timing-observations.json")));

        SpeechTimingMetrics.init(tempDir);
        assertEquals(Duration.ofMillis(125), SpeechTimingMetrics.estimate(
                SpeechTimingStage.SYNTHESIS, "provider", "speaker", 10).orElseThrow());
    }
}
