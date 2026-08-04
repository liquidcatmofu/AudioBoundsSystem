package io.github.liquidcatmofu.abs.speech;

import java.text.Normalizer;
import java.util.Locale;

public record SpeechAssetKey(
        VoiceProfileId voiceProfile,
        Locale locale,
        String semanticId,
        int pronunciationRevision,
        int synthesisProfileRevision
) {
    public SpeechAssetKey {
        if (voiceProfile == null) throw new IllegalArgumentException("voice profile is required");
        if (locale == null || locale.toLanguageTag().equals("und")) {
            throw new IllegalArgumentException("locale is required");
        }
        if (semanticId == null || semanticId.isBlank()) {
            throw new IllegalArgumentException("semantic id is required");
        }
        semanticId = Normalizer.normalize(semanticId.strip(), Normalizer.Form.NFC);
        if (semanticId.length() > 1024) throw new IllegalArgumentException("semantic id is too long");
        if (pronunciationRevision < 0 || synthesisProfileRevision < 0) {
            throw new IllegalArgumentException("revisions must not be negative");
        }
    }
}
