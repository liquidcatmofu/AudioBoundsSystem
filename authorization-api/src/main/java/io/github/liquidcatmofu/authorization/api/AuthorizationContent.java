package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.Organization;
import java.util.List;
/** Authorization-only immutable content passed directly to commit-time checks and mutations. */
public record AuthorizationContent(List<Organization> organizations, List<Membership> memberships, List<Grant> grants) {
    public AuthorizationContent {
        organizations = List.copyOf(organizations);
        memberships = List.copyOf(memberships);
        grants = List.copyOf(grants);
    }
    public AuthorizationContent withOrganizations(List<Organization> value) { return new AuthorizationContent(value, memberships, grants); }
    public AuthorizationContent withMemberships(List<Membership> value) { return new AuthorizationContent(organizations, value, grants); }
    public AuthorizationContent withGrants(List<Grant> value) { return new AuthorizationContent(organizations, memberships, value); }
}
