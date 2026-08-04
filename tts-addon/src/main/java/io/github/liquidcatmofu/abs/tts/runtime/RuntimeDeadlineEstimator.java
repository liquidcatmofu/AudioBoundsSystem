package io.github.liquidcatmofu.abs.tts.runtime;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

final class RuntimeDeadlineEstimator implements DeadlineEstimateSource {
    private static final Duration SAFETY_MARGIN = Duration.ofSeconds(1);

    @Override
    public Estimate estimate(RuntimeVoiceProfile profile, int textLength) {
        EnumMap<SpeechTimingStage, StageEstimate> stages = new EnumMap<>(SpeechTimingStage.class);
        for (SpeechTimingStage stage : SpeechTimingStage.values()) {
            Duration measured = SpeechTimingMetrics.estimate(
                    stage, profile.providerId(), profile.speakerId(), textLength).orElse(null);
            stages.put(stage, measured == null
                    ? new StageEstimate(defaultFor(stage, textLength), false)
                    : new StageEstimate(measured, true));
        }
        Duration total = SAFETY_MARGIN;
        for (StageEstimate stage : stages.values()) total = total.plus(stage.duration());
        return new Estimate(total, SAFETY_MARGIN, Map.copyOf(stages));
    }

    private Duration defaultFor(SpeechTimingStage stage, int textLength) {
        return switch (stage) {
            case PROVIDER_QUEUE -> Duration.ofMillis(500);
            case SYNTHESIS -> Duration.ofMillis(2_000L + Math.min(10_000, textLength) * 20L);
            case TRANSCODE -> Duration.ofMillis(1_500);
            case ABS_REGISTRATION -> Duration.ofMillis(250);
            case TRANSFER -> Duration.ofMillis(1_500);
            case CLIENT_DECODE_START -> Duration.ofMillis(500);
        };
    }

    record Estimate(Duration total, Duration safetyMargin, Map<SpeechTimingStage, StageEstimate> stages) {
        boolean hasMeasuredStage() {
            return stages.values().stream().anyMatch(StageEstimate::measured);
        }
    }

    record StageEstimate(Duration duration, boolean measured) {}
}
