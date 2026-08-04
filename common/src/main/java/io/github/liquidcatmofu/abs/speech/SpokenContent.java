package io.github.liquidcatmofu.abs.speech;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public record SpokenContent(
        String displayText,
        String spokenText,
        Locale locale,
        List<PronunciationHint> pronunciationHints
) {
    public SpokenContent {
        if (spokenText == null || spokenText.isBlank()) {
            throw new IllegalArgumentException("spoken text must not be blank");
        }
        spokenText = Normalizer.normalize(spokenText.strip(), Normalizer.Form.NFC);
        displayText = displayText == null
                ? spokenText : Normalizer.normalize(displayText.strip(), Normalizer.Form.NFC);
        locale = Objects.requireNonNull(locale, "locale");
        pronunciationHints = pronunciationHints == null
                ? List.of() : List.copyOf(pronunciationHints);
    }
}
