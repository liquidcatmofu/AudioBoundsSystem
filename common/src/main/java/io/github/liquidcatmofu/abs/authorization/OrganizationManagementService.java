package io.github.liquidcatmofu.abs.authorization;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

public final class OrganizationManagementService {
    private final SpeechAuthorizationService authorization;
    private final Supplier<ManagementStateSnapshot> stateSupplier;
    private final Transaction transaction;

    public OrganizationManagementService(SpeechAuthorizationService authorization) {
        this(authorization, ManagementState::snapshot, ManagementState::transact);
    }

    OrganizationManagementService(SpeechAuthorizationService authorization,
                                  Supplier<ManagementStateSnapshot> stateSupplier,
                                  Transaction transaction) {
        if (authorization == null || stateSupplier == null || transaction == null) {
            throw new IllegalArgumentException("organization management dependencies are required");
        }
        this.authorization = authorization;
        this.stateSupplier = stateSupplier;
        this.transaction = transaction;
    }

    public Organization create(SpeechActorRef actor, boolean operator,
                               OrganizationId id, String displayName) throws IOException {
        requireOperator(operator);
        if (stateSupplier.get().content().organizations().stream()
                .anyMatch(value -> value.id().equals(id))) {
            throw new IllegalArgumentException("organization id is already reserved");
        }
        Organization organization = new Organization(id, displayName, OrganizationStatus.ACTIVE);
        transaction.transact(actor, GlobalAuthorizationScope.INSTANCE,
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
        transaction.transact(actor, GlobalAuthorizationScope.INSTANCE,
                "organization.archived", id.value(), Map.of("reason", reason.strip()),
                content -> {
                    Organization latest = find(content, id);
                    if (!latest.equals(current)) throw new IllegalStateException("organization changed during archive");
                    return replaceOrganization(content, archived);
                });
        return archived;
    }

    public OrganizationMembership setMembership(
            SpeechActorRef actor,
            boolean operator,
            OrganizationId organizationId,
            UUID playerId,
            Set<OrganizationRole> roles,
            Instant now
    ) throws IOException {
        Organization organization = find(organizationId);
        if (organization.status() != OrganizationStatus.ACTIVE) {
            throw new IllegalStateException("organization is not active");
        }
        requirePermission(actor, operator, organizationId, SpeechPermission.MEMBERSHIP_MANAGE, now);
        OrganizationMembership membership = new OrganizationMembership(
                organizationId, playerId, roles);
        transaction.transact(actor, new OrganizationAuthorizationScope(organizationId),
                "organization.membership.set", playerId.toString(),
                Map.of("roles", roles.stream().map(Enum::name).sorted()
                        .collect(java.util.stream.Collectors.joining(","))),
                content -> {
                    if (find(content, organizationId).status() != OrganizationStatus.ACTIVE) {
                        throw new IllegalStateException("organization is not active");
                    }
                    ManagementAuthorization.require(content, actor, operator,
                            new OrganizationAuthorizationScope(organizationId), SpeechPermission.MEMBERSHIP_MANAGE, now);
                    return replaceMembership(content, membership);
                });
        return membership;
    }

    public void removeMembership(SpeechActorRef actor, boolean operator,
                                 OrganizationId organizationId, UUID playerId,
                                 Instant now, String reason) throws IOException {
        requirePermission(actor, operator, organizationId, SpeechPermission.MEMBERSHIP_MANAGE, now);
        boolean exists = stateSupplier.get().content().memberships().stream()
                .anyMatch(value -> value.organizationId().equals(organizationId)
                        && value.playerId().equals(playerId));
        if (!exists) throw new IllegalArgumentException("organization membership does not exist");
        Map<String, String> details = reason == null || reason.isBlank()
                ? Map.of() : Map.of("reason", reason.strip());
        transaction.transact(actor, new OrganizationAuthorizationScope(organizationId),
                "organization.membership.removed", playerId.toString(), details,
                content -> {
                    ManagementAuthorization.require(content, actor, operator,
                            new OrganizationAuthorizationScope(organizationId), SpeechPermission.MEMBERSHIP_MANAGE, now);
                    if (content.memberships().stream().noneMatch(value -> value.organizationId().equals(organizationId)
                            && value.playerId().equals(playerId))) {
                        throw new IllegalArgumentException("organization membership does not exist");
                    }
                    return removeMembership(content, organizationId, playerId);
                });
    }

    public List<OrganizationMembership> listMemberships(
            SpeechActorRef actor, boolean operator,
            OrganizationId organizationId, Instant now) {
        Organization organization = find(organizationId);
        requirePermission(actor, operator, organizationId,
                SpeechPermission.MEMBERSHIP_MANAGE, now);
        return stateSupplier.get().content().memberships().stream()
                .filter(value -> value.organizationId().equals(organization.id()))
                .sorted(java.util.Comparator.comparing(value -> value.playerId().toString()))
                .toList();
    }

    private void requirePermission(SpeechActorRef actor, boolean operator,
                                   OrganizationId organizationId,
                                   SpeechPermission permission, Instant now) {
        OrganizationAuthorizationScope scope = new OrganizationAuthorizationScope(organizationId);
        SpeechAccessHandle handle = operator
                ? authorization.issueOperatorHandle(actor, scope, now)
                : authorization.issueHandle(actor, scope, now);
        SpeechAuthorizationDecision decision = authorization.check(handle, permission, now);
        if (!decision.allowed()) {
            throw new SecurityException(decision.code() + ": " + decision.message());
        }
    }

    private Organization find(OrganizationId id) {
        if (id == null) throw new IllegalArgumentException("organization id is required");
        return stateSupplier.get().content().organizations().stream()
                .filter(value -> value.id().equals(id))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("organization does not exist"));
    }

    private static Organization find(ManagementStateContent content, OrganizationId id) {
        return content.organizations().stream().filter(value -> value.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("organization does not exist"));
    }

    private static ManagementStateContent replaceOrganization(
            ManagementStateContent content, Organization replacement) {
        List<Organization> organizations = new ArrayList<>(content.organizations());
        organizations.removeIf(value -> value.id().equals(replacement.id()));
        organizations.add(replacement);
        return copy(content, organizations, content.memberships());
    }

    private static ManagementStateContent replaceMembership(
            ManagementStateContent content, OrganizationMembership replacement) {
        List<OrganizationMembership> memberships = new ArrayList<>(content.memberships());
        memberships.removeIf(value -> value.organizationId().equals(replacement.organizationId())
                && value.playerId().equals(replacement.playerId()));
        memberships.add(replacement);
        return copy(content, content.organizations(), memberships);
    }

    private static ManagementStateContent removeMembership(
            ManagementStateContent content, OrganizationId organizationId, UUID playerId) {
        List<OrganizationMembership> memberships = new ArrayList<>(content.memberships());
        memberships.removeIf(value -> value.organizationId().equals(organizationId)
                && value.playerId().equals(playerId));
        return copy(content, content.organizations(), memberships);
    }

    private static ManagementStateContent copy(
            ManagementStateContent content,
            List<Organization> organizations,
            List<OrganizationMembership> memberships) {
        return new ManagementStateContent(organizations, memberships, content.grants(),
                content.ownershipTransfers(), content.catalog(), content.pronunciationDictionary());
    }

    private static void requireOperator(boolean operator) {
        if (!operator) throw new SecurityException("operator authority is required");
    }

    @FunctionalInterface
    interface Transaction {
        ManagementStateSnapshot transact(
                SpeechActorRef actor,
                AuthorizationScope scope,
                String action,
                String targetId,
                Map<String, String> details,
                UnaryOperator<ManagementStateContent> mutation
        ) throws IOException;
    }
}
