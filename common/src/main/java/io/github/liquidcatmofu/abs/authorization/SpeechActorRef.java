package io.github.liquidcatmofu.abs.authorization;

import java.text.Normalizer;
import java.util.UUID;

public record SpeechActorRef(SpeechActorType type, String provider, String subjectId) {
    public SpeechActorRef {
        if (type == null) throw new IllegalArgumentException("actor type is required");
        provider = normalize(provider, "actor provider");
        subjectId = normalize(subjectId, "actor subject id");
        if (provider.length() > 128 || subjectId.length() > 256) {
            throw new IllegalArgumentException("actor reference is too long");
        }
    }

    public static SpeechActorRef player(UUID playerId) {
        if (playerId == null) throw new IllegalArgumentException("player id is required");
        return new SpeechActorRef(SpeechActorType.PLAYER, "minecraft", playerId.toString());
    }

    public static SpeechActorRef anonymous(String provider) {
        return new SpeechActorRef(SpeechActorType.ANONYMOUS, provider, "anonymous");
    }

    private static String normalize(String value, String label) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(label + " is required");
        String normalized = Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
        if (normalized.indexOf('\0') >= 0) throw new IllegalArgumentException(label + " contains NUL");
        return normalized;
    }
}
