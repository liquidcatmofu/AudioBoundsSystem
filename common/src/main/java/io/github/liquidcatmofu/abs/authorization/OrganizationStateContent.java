package io.github.liquidcatmofu.abs.authorization;
import java.util.List;
/** Authorization-only immutable projection; never contains speech or ownership-transfer state. */
public record OrganizationStateContent(List<Organization> organizations,
        List<OrganizationMembership> memberships, List<AuthorizationGrant> grants) {
    public OrganizationStateContent {
        organizations = List.copyOf(organizations);
        memberships = List.copyOf(memberships);
        grants = List.copyOf(grants);
    }
}
