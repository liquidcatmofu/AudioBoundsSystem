package io.github.liquidcatmofu.abs.authorization;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class OrganizationArchiveConfirmations {
    public static final Duration DEFAULT_LIFETIME = Duration.ofSeconds(60);
    private static final OrganizationArchiveConfirmations SHARED = new OrganizationArchiveConfirmations();

    private final Map<UUID, PendingArchive> pending = new HashMap<>();

    /** Process-local shared confirmations used by both commands and the authenticated WebUI. */
    public static OrganizationArchiveConfirmations shared() {
        return SHARED;
    }

    public synchronized PendingArchive request(
            SpeechActorRef actor, OrganizationId organizationId,
            String reason, Instant now) {
        if (actor == null || organizationId == null || now == null) {
            throw new IllegalArgumentException("archive confirmation context is required");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("organization archive reason is required");
        }
        pending.values().removeIf(value -> !now.isBefore(value.expiresAt()));
        pending.entrySet().removeIf(entry -> entry.getValue().actor().equals(actor)
                && entry.getValue().organizationId().equals(organizationId));
        PendingArchive confirmation = new PendingArchive(
                UUID.randomUUID(), actor, organizationId, reason.strip(),
                now.plus(DEFAULT_LIFETIME));
        pending.put(confirmation.token(), confirmation);
        return confirmation;
    }

    public synchronized PendingArchive confirm(
            SpeechActorRef actor, OrganizationId organizationId,
            UUID token, Instant now) {
        if (actor == null || organizationId == null || token == null || now == null) {
            throw new IllegalArgumentException("archive confirmation context is required");
        }
        PendingArchive confirmation = pending.get(token);
        if (confirmation == null
                || !confirmation.actor().equals(actor)
                || !confirmation.organizationId().equals(organizationId)) {
            throw new SecurityException("archive confirmation does not match this actor and organization");
        }
        if (!now.isBefore(confirmation.expiresAt())) {
            pending.remove(token);
            throw new IllegalStateException("archive confirmation expired; request it again");
        }
        pending.remove(token);
        return confirmation;
    }

    public synchronized void clear() {
        pending.clear();
    }

    public record PendingArchive(
            UUID token,
            SpeechActorRef actor,
            OrganizationId organizationId,
            String reason,
            Instant expiresAt
    ) {}
}
