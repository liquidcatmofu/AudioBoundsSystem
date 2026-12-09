package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
public record Grant(UUID grantId, SpeechActorRef actor, ScopeKey scope, Set<PermissionId> permissions,
                    Instant createdAt, Optional<Instant> expiresAt) {
    public Grant {
        if (grantId == null || actor == null || scope == null || permissions == null || permissions.isEmpty()
                || createdAt == null) throw new IllegalArgumentException("grant fields are required");
        permissions = Set.copyOf(permissions);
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
