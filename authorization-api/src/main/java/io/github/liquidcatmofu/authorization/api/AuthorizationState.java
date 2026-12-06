package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.Organization;
import java.util.List;
/** An immutable projection, not another cache or persistence store. */
public record AuthorizationState(long revision, List<Organization> organizations,
                                 List<Membership> memberships, List<Grant> grants) {
    public AuthorizationState {
        if (revision < 0) throw new IllegalArgumentException("negative revision");
        organizations = List.copyOf(organizations);
        memberships = List.copyOf(memberships);
        grants = List.copyOf(grants);
    }
    public AuthorizationState withOrganizations(List<Organization> value) {
        return new AuthorizationState(revision, value, memberships, grants);
    }
    public AuthorizationState withMemberships(List<Membership> value) {
        return new AuthorizationState(revision, organizations, value, grants);
    }
    public AuthorizationState withGrants(List<Grant> value) {
        return new AuthorizationState(revision, organizations, memberships, value);
    }
}
