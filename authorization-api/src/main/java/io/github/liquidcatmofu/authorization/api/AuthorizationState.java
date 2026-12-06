package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.Organization;
import java.util.List;
/** A revisioned projection of a committed host snapshot; content has no independent revision. */
public record AuthorizationState(long revision, AuthorizationContent content) {
    public AuthorizationState {
        if (revision < 0 || content == null) throw new IllegalArgumentException("invalid authorization state");
    }
    public AuthorizationState(long revision, List<Organization> organizations, List<Membership> memberships, List<Grant> grants) {
        this(revision, new AuthorizationContent(organizations, memberships, grants));
    }
    public List<Organization> organizations() { return content.organizations(); }
    public List<Membership> memberships() { return content.memberships(); }
    public List<Grant> grants() { return content.grants(); }
    public AuthorizationState withOrganizations(List<Organization> value) { return new AuthorizationState(revision, content.withOrganizations(value)); }
    public AuthorizationState withMemberships(List<Membership> value) { return new AuthorizationState(revision, content.withMemberships(value)); }
    public AuthorizationState withGrants(List<Grant> value) { return new AuthorizationState(revision, content.withGrants(value)); }
}
