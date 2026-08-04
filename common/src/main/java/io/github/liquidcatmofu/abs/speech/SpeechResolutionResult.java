package io.github.liquidcatmofu.abs.speech;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public record SpeechResolutionResult(
        SpeechResolutionMethod method,
        Optional<PreparedSpeech> speech,
        List<SpeechDiagnostic> diagnostics,
        boolean metDeadline,
        Instant resolvedAt
) {
    public SpeechResolutionResult {
        if (method == null) throw new IllegalArgumentException("method is required");
        speech = speech == null ? Optional.empty() : speech;
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        if (resolvedAt == null) throw new IllegalArgumentException("resolvedAt is required");
        if (method == SpeechResolutionMethod.UNAVAILABLE && speech.isPresent()) {
            throw new IllegalArgumentException("unavailable result must not contain speech");
        }
        if (method != SpeechResolutionMethod.UNAVAILABLE && speech.isEmpty()) {
            throw new IllegalArgumentException("effective result must contain speech");
        }
        if (method == SpeechResolutionMethod.SUBTITLE_ONLY
                && speech.map(value -> !value.segments().isEmpty()).orElse(false)) {
            throw new IllegalArgumentException("subtitle-only result must not contain audio segments");
        }
    }
}
