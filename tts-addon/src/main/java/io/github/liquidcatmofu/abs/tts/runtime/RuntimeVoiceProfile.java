package io.github.liquidcatmofu.abs.tts.runtime;

import io.github.liquidcatmofu.abs.speech.VoiceProfileId;

import java.util.Map;

public record RuntimeVoiceProfile(
        VoiceProfileId id,
        String providerId,
        String speakerId,
        Map<String, Double> parameters,
        int revision
) {
    public RuntimeVoiceProfile {
        if (id == null) throw new IllegalArgumentException("id is required");
        if (providerId == null || providerId.isBlank()) throw new IllegalArgumentException("providerId is required");
        if (speakerId == null || speakerId.isBlank()) throw new IllegalArgumentException("speakerId is required");
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
        if (revision < 0) throw new IllegalArgumentException("revision must not be negative");
    }
}
