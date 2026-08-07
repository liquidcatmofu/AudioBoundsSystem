package io.github.liquidcatmofu.abs.speech;

import io.github.liquidcatmofu.abs.authorization.AuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;

import java.text.Normalizer;
import java.time.Instant;
import java.util.Optional;

/** Immutable provenance for the most recent explicit review decision. */
public record SpeechReviewProvenance(
        SpeechActorRef reviewer,
        AuthorizationScope scope,
        Instant reviewedAt,
        Optional<String> reason
) {
    public SpeechReviewProvenance {
        if (reviewer == null || scope == null || reviewedAt == null) {
            throw new IllegalArgumentException("review provenance fields are required");
        }
        reason = reason == null ? Optional.empty() : reason.map(SpeechReviewProvenance::normalizeReason);
    }

    private static String normalizeReason(String value) {
        String normalized = Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
        if (normalized.isBlank()) throw new IllegalArgumentException("review reason must not be blank");
        if (normalized.indexOf('\0') >= 0) throw new IllegalArgumentException("review reason contains NUL");
        if (normalized.length() > 1024) throw new IllegalArgumentException("review reason is too long");
        return normalized;
    }
}
