package io.github.liquidcatmofu.abs.tts.runtime;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import io.github.liquidcatmofu.abs.io.AtomicFiles;
import io.github.liquidcatmofu.abs.tts.TTSAddon;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** World-scoped exponential moving averages for deadline diagnostics. */
public final class SpeechTimingMetrics {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type MAP_TYPE = new TypeToken<Map<String, Sample>>() {}.getType();
    private static final double ALPHA = 0.25D;
    private static final Map<String, Sample> samples = new HashMap<>();
    private static Path persistenceFile;

    private SpeechTimingMetrics() {}

    public static synchronized void init(Path worldRoot) {
        persistenceFile = worldRoot.resolve("abs_speech").resolve("timing-observations.json");
        samples.clear();
        if (!Files.isRegularFile(persistenceFile)) return;
        try {
            Map<String, Sample> loaded = GSON.fromJson(
                    Files.readString(persistenceFile, StandardCharsets.UTF_8), MAP_TYPE);
            if (loaded != null) {
                loaded.forEach((key, sample) -> {
                    if (key != null && sample != null && sample.valid()) samples.put(key, sample);
                });
            }
        } catch (IOException | RuntimeException e) {
            TTSAddon.LOGGER.warn("ABS TTS: ignoring invalid speech timing observations", e);
        }
    }

    public static synchronized Optional<Duration> estimate(
            SpeechTimingStage stage, String providerId, String speakerId, int textLength) {
        Sample sample = samples.get(key(stage, providerId, speakerId, textLength));
        if (sample == null || !sample.valid()) return Optional.empty();
        return Optional.of(Duration.ofMillis(Math.max(1L, Math.round(sample.emaMillis))));
    }

    public static synchronized void record(
            SpeechTimingStage stage, String providerId, String speakerId, int textLength, Duration duration) {
        if (stage == null || duration == null || duration.isNegative()) return;
        String key = key(stage, providerId, speakerId, textLength);
        double millis = Math.max(0.0D, duration.toNanos() / 1_000_000.0D);
        Sample previous = samples.get(key);
        Sample updated = previous == null
                ? new Sample(millis, 1L)
                : new Sample(previous.emaMillis + ALPHA * (millis - previous.emaMillis), previous.count + 1L);
        samples.put(key, updated);
        persist();
    }

    static synchronized void clearForTests() {
        samples.clear();
        persistenceFile = null;
    }

    private static void persist() {
        if (persistenceFile == null) return;
        try {
            Files.createDirectories(persistenceFile.getParent());
            AtomicFiles.writeString(persistenceFile, GSON.toJson(samples, MAP_TYPE), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            TTSAddon.LOGGER.warn("ABS TTS: failed to persist speech timing observations", e);
        }
    }

    private static String key(SpeechTimingStage stage, String providerId, String speakerId, int textLength) {
        String provider = providerId == null ? "" : providerId;
        String speaker = speakerId == null ? "" : speakerId;
        return stage.name() + '|' + provider.length() + ':' + provider
                + '|' + speaker.length() + ':' + speaker + '|' + bucket(textLength);
    }

    private static int bucket(int textLength) {
        if (textLength <= 20) return 20;
        if (textLength <= 80) return 80;
        if (textLength <= 240) return 240;
        return 10_000;
    }

    private static final class Sample {
        double emaMillis;
        long count;

        Sample(double emaMillis, long count) {
            this.emaMillis = emaMillis;
            this.count = count;
        }

        boolean valid() {
            return Double.isFinite(emaMillis) && emaMillis >= 0.0D && count > 0L;
        }
    }
}
