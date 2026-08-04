package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record ManagementStateSnapshot(
        int schemaVersion,
        long revision,
        Instant updatedAt,
        ManagementStateContent content,
        List<SpeechAuditEvent> auditEvents
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    public ManagementStateSnapshot {
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported management state schema version: " + schemaVersion);
        }
        if (revision < 0) throw new IllegalArgumentException("management state revision must not be negative");
        if (updatedAt == null) throw new IllegalArgumentException("management state update time is required");
        if (content == null) throw new IllegalArgumentException("management state content is required");
        if (auditEvents == null) throw new IllegalArgumentException("audit event list is required");
        Map<UUID, SpeechAuditEvent> unique = new LinkedHashMap<>();
        for (SpeechAuditEvent event : auditEvents) {
            if (event == null || unique.putIfAbsent(event.eventId(), event) != null) {
                throw new IllegalArgumentException("audit event list contains null or duplicate identity");
            }
        }
        auditEvents = List.copyOf(unique.values());
    }

    public static ManagementStateSnapshot empty() {
        return new ManagementStateSnapshot(CURRENT_SCHEMA_VERSION, 0, Instant.EPOCH,
                ManagementStateContent.empty(), List.of());
    }
}
