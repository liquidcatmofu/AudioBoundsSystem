package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Fail-closed services used when a registered authorization provider failed to initialize. */
final class FailedManagementServices implements ManagementServices {
    private final String code;
    private final String message;

    FailedManagementServices(String code, String message) {
        this.code = code;
        this.message = message;
    }

    private AuthorizationFeatureUnavailableException failure() {
        return new AuthorizationFeatureUnavailableException(code, message);
    }

    @Override
    public OrganizationManagement organizations() {
        return new OrganizationManagement() {
            @Override public Organization create(SpeechActorRef a, boolean o, OrganizationId id, String n) { throw failure(); }
            @Override public Organization archive(SpeechActorRef a, boolean o, OrganizationId id, String r) { throw failure(); }
            @Override public OrganizationMembership setMembership(SpeechActorRef a, boolean o, OrganizationId id, UUID p, Set<OrganizationRole> r, Instant t) { throw failure(); }
            @Override public OrganizationMembership setMembership(SpeechActorRef a, boolean o, OrganizationId id, UUID p, Set<OrganizationRole> r, Set<OrganizationRole> e, Instant t) { throw failure(); }
            @Override public void removeMembership(SpeechActorRef a, boolean o, OrganizationId id, UUID p, Instant t, String r) { throw failure(); }
            @Override public void removeMembership(SpeechActorRef a, boolean o, OrganizationId id, UUID p, Instant t, String r, Set<OrganizationRole> e) { throw failure(); }
            @Override public List<OrganizationMembership> listMemberships(SpeechActorRef a, boolean o, OrganizationId id, Instant t) { throw failure(); }
        };
    }

    @Override
    public PublicGrantManagement grants() {
        return new PublicGrantManagement() {
            @Override public AuthorizationGrant grant(SpeechActorRef a, boolean o, SpeechActorRef s, Set<SpeechPermission> p, Instant n, Optional<Instant> e, Optional<String> r) { throw failure(); }
            @Override public AuthorizationGrant revoke(SpeechActorRef a, boolean o, UUID id, Optional<String> r) { throw failure(); }
            @Override public List<AuthorizationGrant> list(SpeechActorRef a, boolean o) { throw failure(); }
        };
    }

    @Override
    public OwnershipTransferOperations transfers() {
        return new OwnershipTransferOperations() {
            @Override public OwnershipTransferRequest request(SpeechActorRef a, boolean o, WorldObjectIdentity i, WorldObjectOwner t, Instant n, Duration e) { throw failure(); }
            @Override public OwnershipTransferRequest accept(UUID id, SpeechActorRef a, boolean o, Instant n) { throw failure(); }
            @Override public OwnershipTransferRequest reject(UUID id, SpeechActorRef a, boolean o, Instant n, String r) { throw failure(); }
            @Override public OwnershipTransferRequest cancel(UUID id, SpeechActorRef a, boolean o, Instant n) { throw failure(); }
            @Override public List<OwnershipTransferRequest> expireDue(SpeechActorRef a, Instant n) { throw failure(); }
            @Override public WorldObjectIdentity complete(UUID id, SpeechActorRef a, WorldObjectIdentity i, Instant n) { throw failure(); }
            @Override public WorldObjectIdentity completeWithOperatorOverride(UUID id, SpeechActorRef a, boolean o, WorldObjectIdentity i, Instant n, String r) { throw failure(); }
            @Override public List<OwnershipTransferRequest> completedFor(WorldObjectId id) { return List.of(); }
            @Override public List<OwnershipTransferRequest> visibleActive(SpeechActorRef a, boolean o, Instant n) { return List.of(); }
        };
    }

    @Override
    public ReviewOperations reviews() {
        throw failure();
    }

    @Override
    public OrganizationDirectory directory() {
        return new OrganizationDirectory() {
            @Override public Snapshot snapshot() {
                return new Snapshot(List.of(), List.of());
            }
        };
    }
}
