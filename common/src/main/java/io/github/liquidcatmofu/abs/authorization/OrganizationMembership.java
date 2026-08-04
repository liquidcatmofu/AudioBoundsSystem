package io.github.liquidcatmofu.abs.authorization;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

public record OrganizationMembership(
        OrganizationId organizationId,
        UUID playerId,
        Set<OrganizationRole> roles
) {
    public OrganizationMembership {
        if (organizationId == null) throw new IllegalArgumentException("organization id is required");
        if (playerId == null) throw new IllegalArgumentException("player id is required");
        if (roles == null || roles.isEmpty()) throw new IllegalArgumentException("at least one role is required");
        roles = Collections.unmodifiableSet(EnumSet.copyOf(roles));
    }

    public boolean permits(SpeechPermission permission) {
        return roles.stream().anyMatch(role -> role.permits(permission));
    }
}
