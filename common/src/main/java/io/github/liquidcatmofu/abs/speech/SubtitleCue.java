package io.github.liquidcatmofu.abs.speech;

import java.time.Duration;

public record SubtitleCue(Duration start, Duration end, String text) {
    public SubtitleCue {
        if (start == null || start.isNegative()) throw new IllegalArgumentException("start must not be negative");
        if (end == null || end.compareTo(start) < 0) throw new IllegalArgumentException("end must follow start");
        if (text == null || text.isBlank()) throw new IllegalArgumentException("subtitle text is required");
    }
}
