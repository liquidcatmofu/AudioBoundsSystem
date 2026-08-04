package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public record AuthorizationGrant(
        UUID grantId,
        SpeechActorRef actor,
        AuthorizationScope scope,
        Set<SpeechPermission> permissions,
        Instant createdAt,
        Optional<Instant> expiresAt
) {
    public AuthorizationGrant {
        if (grantId == null) throw new IllegalArgumentException("grant id is required");
        if (actor == null) throw new IllegalArgumentException("grant actor is required");
        if (scope == null) throw new IllegalArgumentException("grant scope is required");
        if (permissions == null || permissions.isEmpty()) {
            throw new IllegalArgumentException("at least one permission is required");
        }
        permissions = Collections.unmodifiableSet(EnumSet.copyOf(permissions));
        if (createdAt == null) throw new IllegalArgumentException("grant creation time is required");
        expiresAt = expiresAt == null ? Optional.empty() : expiresAt;
        if (expiresAt.filter(value -> !value.isAfter(createdAt)).isPresent()) {
            throw new IllegalArgumentException("grant expiry must be after creation");
        }
    }

    public boolean isActiveAt(Instant instant) {
        if (instant == null) throw new IllegalArgumentException("instant is required");
        return !instant.isBefore(createdAt) && expiresAt.map(instant::isBefore).orElse(true);
    }
}
