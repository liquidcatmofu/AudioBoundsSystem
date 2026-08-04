package io.github.liquidcatmofu.abs.authorization;

import java.text.Normalizer;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public record SpeechAuditEvent(
        UUID eventId,
        Instant occurredAt,
        SpeechActorRef actor,
        AuthorizationScope scope,
        String action,
        String targetId,
        Map<String, String> details
) {
    public SpeechAuditEvent {
        if (eventId == null) throw new IllegalArgumentException("audit event id is required");
        if (occurredAt == null) throw new IllegalArgumentException("audit event time is required");
        if (actor == null) throw new IllegalArgumentException("audit actor is required");
        if (scope == null) throw new IllegalArgumentException("audit scope is required");
        action = normalized(action, "audit action", 128);
        targetId = normalized(targetId, "audit target", 1024);
        if (details == null) throw new IllegalArgumentException("audit details are required");
        Map<String, String> copied = new LinkedHashMap<>();
        details.forEach((key, value) -> copied.put(
                normalized(key, "audit detail key", 128),
                normalized(value, "audit detail value", 4096)));
        details = Map.copyOf(copied);
    }

    private static String normalized(String value, String label, int maximumLength) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(label + " is required");
        String normalized = Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
        if (normalized.indexOf('\0') >= 0) throw new IllegalArgumentException(label + " contains NUL");
        if (normalized.length() > maximumLength) throw new IllegalArgumentException(label + " is too long");
        return normalized;
    }
}
