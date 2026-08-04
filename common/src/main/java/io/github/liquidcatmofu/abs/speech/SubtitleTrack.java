package io.github.liquidcatmofu.abs.speech;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

public record SubtitleTrack(Locale locale, List<SubtitleCue> cues) {
    public SubtitleTrack {
        locale = Objects.requireNonNull(locale, "locale");
        cues = cues == null ? List.of() : List.copyOf(cues);
    }

    public static SubtitleTrack empty(Locale locale) {
        return new SubtitleTrack(locale, List.of());
    }
}
