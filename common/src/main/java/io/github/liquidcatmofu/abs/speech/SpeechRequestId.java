package io.github.liquidcatmofu.abs.speech;

import java.util.Objects;
import java.util.UUID;

public record SpeechRequestId(UUID value) {
    public SpeechRequestId {
        Objects.requireNonNull(value, "value");
    }

    public static SpeechRequestId random() {
        return new SpeechRequestId(UUID.randomUUID());
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
