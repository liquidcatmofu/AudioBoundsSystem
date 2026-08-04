package io.github.liquidcatmofu.abs.speech;

import java.time.Duration;
import java.util.List;

public record PreparedSpeech(
        List<PreparedSpeechSegment> segments,
        Duration estimatedDuration,
        SubtitleTrack subtitles,
        SpeechProvenance provenance
) {
    public PreparedSpeech {
        segments = segments == null ? List.of() : List.copyOf(segments);
        if (estimatedDuration == null || estimatedDuration.isNegative()) {
            throw new IllegalArgumentException("estimatedDuration must not be negative");
        }
        if (subtitles == null) throw new IllegalArgumentException("subtitles are required");
        if (provenance == null) throw new IllegalArgumentException("provenance is required");
        if (segments.size() > 256) throw new IllegalArgumentException("too many prepared segments");
    }
}
