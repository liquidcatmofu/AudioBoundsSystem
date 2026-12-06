package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import java.util.Set;
import java.util.UUID;
public record Membership(OrganizationId organizationId, UUID playerId, Set<String> roles) {
    public Membership {
        if (organizationId == null || playerId == null || roles == null || roles.isEmpty()) {
            throw new IllegalArgumentException("membership identity and roles are required");
        }
        roles = Set.copyOf(roles);
    }
}
