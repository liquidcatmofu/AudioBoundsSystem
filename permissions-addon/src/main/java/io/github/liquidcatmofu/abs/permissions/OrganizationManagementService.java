package io.github.liquidcatmofu.abs.permissions;
import io.github.liquidcatmofu.abs.authorization.*;

import io.github.liquidcatmofu.authorization.api.OrganizationOperations;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.function.*;
import java.util.stream.Collectors;
/** Compatibility facade; standard organization management lives exclusively in core. */
public final class OrganizationManagementService implements OrganizationManagement {
    private final OrganizationOperations delegate;
    public OrganizationManagementService(SpeechAuthorizationService authorization) {
        this(authorization, ManagementState::snapshot, ManagementState::transact);
    }
    public OrganizationManagementService(SpeechAuthorizationService authorization, Supplier<ManagementStateSnapshot> snapshots, Transaction transaction) {
        if (authorization == null || snapshots == null || transaction == null) throw new IllegalArgumentException("organization management dependencies are required");
        delegate = PermissionsComposition.organizations(new ManagementStateAuthorizationAdapter(snapshots, transaction::transact), authorization);
    }
    public Organization create(SpeechActorRef actor, boolean operator, OrganizationId id, String name) throws IOException {
        return delegate.create(actor, operator, id, name);
    }
    public Organization archive(SpeechActorRef actor, boolean operator, OrganizationId id, String reason) throws IOException {
        return delegate.archive(actor, operator, id, reason);
    }
    public OrganizationMembership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player, Set<OrganizationRole> roles, Instant now) throws IOException {
        return AuthorizationMappings.membership(delegate.setMembership(actor, operator, id, player,
                roles == null ? null : roles.stream().map(Enum::name).collect(Collectors.toUnmodifiableSet()), now));
    }
    public OrganizationMembership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player, Set<OrganizationRole> roles, Set<OrganizationRole> expectedRoles, Instant now) throws IOException {
        return AuthorizationMappings.membership(delegate.setMembership(actor, operator, id, player,
                roles == null ? null : roles.stream().map(Enum::name).collect(Collectors.toUnmodifiableSet()),
                expectedRoles == null ? null : expectedRoles.stream().map(Enum::name).collect(Collectors.toUnmodifiableSet()),
                now));
    }
    public void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player, Instant now, String reason) throws IOException {
        delegate.removeMembership(actor, operator, id, player, now, reason);
    }
    public void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player, Instant now, String reason, Set<OrganizationRole> expectedRoles) throws IOException {
        delegate.removeMembership(actor, operator, id, player, now, reason,
                expectedRoles == null ? null : expectedRoles.stream().map(Enum::name).collect(Collectors.toUnmodifiableSet()));
    }
    public List<OrganizationMembership> listMemberships(SpeechActorRef actor, boolean operator, OrganizationId id, Instant now) {
        return delegate.listMemberships(actor, operator, id, now).stream().map(AuthorizationMappings::membership).toList();
    }
    @FunctionalInterface
    public interface Transaction {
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




