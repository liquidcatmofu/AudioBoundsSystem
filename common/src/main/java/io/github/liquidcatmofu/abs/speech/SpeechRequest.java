package io.github.liquidcatmofu.abs.speech;

import java.time.Instant;
import java.util.Objects;

public record SpeechRequest(
        SpeechRequestId id,
        VoiceProfileId voiceProfile,
        SpokenContent content,
        SpeechPriority priority,
        Instant requiredBy,
        CachePolicy cachePolicy,
        ResolutionPolicy resolutionPolicy
) {
    public SpeechRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(voiceProfile, "voiceProfile");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(requiredBy, "requiredBy");
        Objects.requireNonNull(cachePolicy, "cachePolicy");
        Objects.requireNonNull(resolutionPolicy, "resolutionPolicy");
    }
}
