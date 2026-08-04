package io.github.liquidcatmofu.abs.speech;

import java.text.Normalizer;

/** Opaque, provider-neutral voice profile identifier. */
public record VoiceProfileId(String value) {
    public VoiceProfileId {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("voice profile id must not be blank");
        }
        value = Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
        if (value.length() > 256) {
            throw new IllegalArgumentException("voice profile id exceeds 256 characters");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
