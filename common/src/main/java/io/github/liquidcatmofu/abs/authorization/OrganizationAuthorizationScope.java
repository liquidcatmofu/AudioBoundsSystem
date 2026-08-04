package io.github.liquidcatmofu.abs.authorization;

public record OrganizationAuthorizationScope(OrganizationId organizationId) implements AuthorizationScope {
    public OrganizationAuthorizationScope {
        if (organizationId == null) throw new IllegalArgumentException("organization id is required");
    }
}
