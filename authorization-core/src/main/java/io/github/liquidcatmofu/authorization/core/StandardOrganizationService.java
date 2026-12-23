package io.github.liquidcatmofu.authorization.core;

import io.github.liquidcatmofu.authorization.api.*;
import io.github.liquidcatmofu.abs.authorization.*;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

public final class StandardOrganizationService implements OrganizationOperations {
    private final StandardAuthorizationService authorization;
    private final AuthorizationCheck initialCheck;
    private final AuthorizationStateStore state;
    private final PermissionId membershipPermission;
    private final ScopeKey global;
    private final java.util.function.Function<OrganizationId,ScopeKey> organizationScope;

    public StandardOrganizationService(StandardAuthorizationService authorization, AuthorizationStateStore state,
            PermissionId membershipPermission, ScopeKey global,
            java.util.function.Function<OrganizationId,ScopeKey> organizationScope, AuthorizationCheck initialCheck) {
        this.authorization = authorization;
        this.initialCheck = initialCheck;
        this.state = state;
        this.membershipPermission = membershipPermission;
        this.global = global;
        this.organizationScope = organizationScope;
    }

    public Organization create(SpeechActorRef actor, boolean operator,
                               OrganizationId id, String displayName) throws IOException {
        requireOperator(operator);
        if (state.snapshot().organizations().stream()
                .anyMatch(value -> value.id().equals(id))) {
            throw new IllegalArgumentException("organization id is already reserved");
        }
        Organization organization = new Organization(id, displayName, OrganizationStatus.ACTIVE);
        transact(actor, global,
                "organization.created", id.value(), Map.of("displayName", organization.displayName()),
                content -> {
                    if (content.organizations().stream().anyMatch(value -> value.id().equals(id))) {
                        throw new IllegalArgumentException("organization id is already reserved");
                    }
                    return replaceOrganization(content, organization);
                });
        return organization;
    }

    public Organization archive(SpeechActorRef actor, boolean operator,
                                OrganizationId id, String reason) throws IOException {
        requireOperator(operator);
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("organization archive reason is required");
        }
        Organization current = find(id);
        if (current.status() != OrganizationStatus.ACTIVE) {
            throw new IllegalStateException("only active organizations can be archived");
        }
        Organization archived = new Organization(id, current.displayName(), OrganizationStatus.ARCHIVED);
        transact(actor, global,
                "organization.archived", id.value(), Map.of("reason", reason.strip()),
                content -> {
                    Organization latest = find(content, id);
                    if (!latest.equals(current)) {
                        throw new OrganizationManagementConflict("organization changed during archive");
                    }
                    return replaceOrganization(content, archived);
                });
        return archived;
    }

    public Membership setMembership(
            SpeechActorRef actor,
            boolean operator,
            OrganizationId organizationId,
            UUID playerId,
            Set<String> roles,
            Instant now
    ) throws IOException {
        return setMembership(actor, operator, organizationId, playerId, roles, null, now);
    }

    public Membership setMembership(
            SpeechActorRef actor,
            boolean operator,
            OrganizationId organizationId,
            UUID playerId,
            Set<String> roles,
            Set<String> expectedRoles,
            Instant now
    ) throws IOException {
        Organization organization = find(organizationId);
        if (organization.status() != OrganizationStatus.ACTIVE) {
            throw new IllegalStateException("organization is not active");
        }
        requirePermission(actor, operator, organizationId, membershipPermission, now);
        Membership membership = new Membership(
                organizationId, playerId, roles);
        Set<String> expected = expectedRoles == null ? null : Set.copyOf(expectedRoles);
        transact(actor, organizationScope.apply(organizationId),
                "organization.membership.set", playerId.toString(),
                Map.of("roles", membership.roles().stream().sorted()
                        .collect(java.util.stream.Collectors.joining(","))),
                content -> {
                    if (find(content, organizationId).status() != OrganizationStatus.ACTIVE) {
                        throw new IllegalStateException("organization is not active");
                    }
                    requirePermission(content, actor, operator, organizationId, membershipPermission, now);
                    if (expected != null) {
                        Set<String> actual = content.memberships().stream()
                                .filter(value -> value.organizationId().equals(organizationId)
                                        && value.playerId().equals(playerId))
                                .map(Membership::roles).findFirst().orElse(Set.of());
                        if (!actual.equals(expected)) {
                            throw new OrganizationManagementConflict("organization membership changed");
                        }
                    }
                    return replaceMembership(content, membership);
                });
        return membership;
    }

    public void removeMembership(SpeechActorRef actor, boolean operator,
                                 OrganizationId organizationId, UUID playerId,
                                 Instant now, String reason) throws IOException {
        removeMembership(actor, operator, organizationId, playerId, now, reason, null);
    }

    public void removeMembership(SpeechActorRef actor, boolean operator,
                                 OrganizationId organizationId, UUID playerId,
                                 Instant now, String reason, Set<String> expectedRoles) throws IOException {
        requirePermission(actor, operator, organizationId, membershipPermission, now);
        Set<String> expected = expectedRoles == null ? null : Set.copyOf(expectedRoles);
        if (expected == null) {
            boolean exists = state.snapshot().memberships().stream()
                    .anyMatch(value -> value.organizationId().equals(organizationId)
                            && value.playerId().equals(playerId));
            if (!exists) throw new IllegalArgumentException("organization membership does not exist");
        }
        Map<String, String> details = reason == null || reason.isBlank()
                ? Map.of() : Map.of("reason", reason.strip());
        transact(actor, organizationScope.apply(organizationId),
                "organization.membership.removed", playerId.toString(), details,
                content -> {
                    if (expected != null) {
                        Organization organization = find(content, organizationId);
                        if (organization.status() != OrganizationStatus.ACTIVE) {
                            throw new OrganizationManagementConflict("organization is not active");
                        }
                    }
                    requirePermission(content, actor, operator, organizationId, membershipPermission, now);
                    var latest = content.memberships().stream()
                            .filter(value -> value.organizationId().equals(organizationId)
                                    && value.playerId().equals(playerId))
                            .findFirst().orElse(null);
                    if (latest == null) {
                        if (expected != null) {
                            throw new OrganizationManagementConflict("organization membership changed");
                        }
                        throw new IllegalArgumentException("organization membership does not exist");
                    }
                    if (expected != null && !latest.roles().equals(expected)) {
                        throw new OrganizationManagementConflict("organization membership changed");
                    }
                    return removeMembership(content, organizationId, playerId);
                });
    }

    public List<Membership> listMemberships(
            SpeechActorRef actor, boolean operator,
            OrganizationId organizationId, Instant now) {
        AuthorizationState snapshot = state.snapshot();
        Organization organization = find(snapshot.content(), organizationId);
        SpeechAuthorizationDecision decision = authorization.evaluate(snapshot, actor, operator,
                organizationScope.apply(organizationId), membershipPermission, now);
        if (!decision.allowed()) {
            throw new SecurityException(decision.code() + ": " + decision.message());
        }
        return snapshot.content().memberships().stream()
                .filter(value -> value.organizationId().equals(organization.id()))
                .sorted(java.util.Comparator.comparing(value -> value.playerId().toString()))
                .toList();
    }

    private void requirePermission(SpeechActorRef actor, boolean operator, OrganizationId id,
                                   PermissionId permission, Instant now) {
        SpeechAuthorizationDecision decision = initialCheck.check(actor, operator, organizationScope.apply(id), permission, now);
        if (!decision.allowed()) throw new SecurityException(decision.code() + ": " + decision.message());
    }
    private void requirePermission(AuthorizationContent latest, SpeechActorRef actor, boolean operator,
                                   OrganizationId id, PermissionId permission, Instant now) {
        SpeechAuthorizationDecision decision = authorization.evaluate(latest, actor, operator, organizationScope.apply(id), permission, now);
        if (!decision.allowed()) throw new SecurityException(decision.code() + ": " + decision.message());
    }

    private Organization find(OrganizationId id) {
        if (id == null) throw new IllegalArgumentException("organization id is required");
        return state.snapshot().organizations().stream()
                .filter(value -> value.id().equals(id))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("organization does not exist"));
    }

    private static Organization find(AuthorizationContent content, OrganizationId id) {
        return content.organizations().stream().filter(value -> value.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("organization does not exist"));
    }

    private static AuthorizationContent replaceOrganization(
            AuthorizationContent content, Organization replacement) {
        List<Organization> organizations = new ArrayList<>(content.organizations());
        organizations.removeIf(value -> value.id().equals(replacement.id()));
        organizations.add(replacement);
        return copy(content, organizations, content.memberships());
    }

    private static AuthorizationContent replaceMembership(
            AuthorizationContent content, Membership replacement) {
        List<Membership> memberships = new ArrayList<>(content.memberships());
        memberships.removeIf(value -> value.organizationId().equals(replacement.organizationId())
                && value.playerId().equals(replacement.playerId()));
        memberships.add(replacement);
        return copy(content, content.organizations(), memberships);
    }

    private static AuthorizationContent removeMembership(
            AuthorizationContent content, OrganizationId organizationId, UUID playerId) {
        List<Membership> memberships = new ArrayList<>(content.memberships());
        memberships.removeIf(value -> value.organizationId().equals(organizationId)
                && value.playerId().equals(playerId));
        return copy(content, content.organizations(), memberships);
    }

    private static AuthorizationContent copy(
            AuthorizationContent content,
            List<Organization> organizations,
            List<Membership> memberships) {
        return new AuthorizationContent(organizations, memberships, content.grants());
    }

    private static void requireOperator(boolean operator) {
        if (!operator) throw new SecurityException("operator authority is required");
    }

    private AuthorizationState transact(SpeechActorRef actor, ScopeKey scope, String action, String target,
            Map<String,String> details, UnaryOperator<AuthorizationContent> mutation) throws IOException {
        return state.transact(new AuditContext(actor, scope, action, target, details), mutation);
    }
}
