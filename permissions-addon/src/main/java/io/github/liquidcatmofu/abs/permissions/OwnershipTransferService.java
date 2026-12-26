package io.github.liquidcatmofu.abs.permissions;
import io.github.liquidcatmofu.abs.authorization.*;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

public final class OwnershipTransferService implements OwnershipTransferOperations {
    public static final Duration DEFAULT_EXPIRY = Duration.ofHours(24);
    public static final Duration MAXIMUM_EXPIRY = Duration.ofDays(7);

    private final SpeechAuthorizationService authorization;
    private final Supplier<ManagementStateSnapshot> stateSupplier;
    private final Transaction transaction;

    public OwnershipTransferService(SpeechAuthorizationService authorization) {
        this(authorization, ManagementState::snapshot, ManagementState::transact);
    }

    public OwnershipTransferService(SpeechAuthorizationService authorization,
                             Supplier<ManagementStateSnapshot> stateSupplier,
                             Transaction transaction) {
        if (authorization == null || stateSupplier == null || transaction == null) {
            throw new IllegalArgumentException("ownership transfer dependencies are required");
        }
        this.authorization = authorization;
        this.stateSupplier = stateSupplier;
        this.transaction = transaction;
    }

    public OwnershipTransferRequest request(
            SpeechActorRef actor,
            boolean operator,
            WorldObjectIdentity identity,
            WorldObjectOwner target,
            Instant now,
            Duration expiry
    ) throws IOException {
        requireTime(now);
        if (identity == null || target == null) {
            throw new IllegalArgumentException("current identity and target owner are required");
        }
        if (identity.owner().equals(target)) {
            throw new IllegalArgumentException("ownership transfer target must differ from source");
        }
        if (expiry == null || expiry.isZero() || expiry.isNegative()
                || expiry.compareTo(MAXIMUM_EXPIRY) > 0) {
            throw new IllegalArgumentException("ownership transfer expiry must be within seven days");
        }
        requirePermission(actor, operator, identity, SpeechPermission.WORLD_OBJECT_TRANSFER, now);
        requireTargetCanReceive(target);
        ManagementStateSnapshot current = stateSupplier.get();
        boolean alreadyPending = current.content().ownershipTransfers().stream()
                .anyMatch(value -> value.objectId().equals(identity.objectId())
                        && ((value.status() == OwnershipTransferStatus.PENDING
                        && now.isBefore(value.expiresAt()))
                        || value.status() == OwnershipTransferStatus.ACCEPTED));
        if (alreadyPending) throw new IllegalStateException("world object already has an active transfer");

        OwnershipTransferRequest request = new OwnershipTransferRequest(
                UUID.randomUUID(), identity.objectId(), identity.ownershipRevision(),
                identity.owner(), target, actor, now, now.plus(expiry), OwnershipTransferStatus.PENDING);
        transaction.transact(actor, scope(identity), "ownership.transfer.requested",
                request.requestId().toString(), transferDetails(request, Map.of()),
                content -> {
                    ManagementAuthorization.require(content, actor, operator, scope(identity),
                            SpeechPermission.WORLD_OBJECT_TRANSFER, now);
                    if (target.kind() == WorldObjectOwner.Kind.ORGANIZATION && content.organizations().stream()
                            .noneMatch(value -> value.id().equals(target.organizationId().orElseThrow())
                                    && value.status() == OrganizationStatus.ACTIVE)) {
                        throw new IllegalArgumentException("target organization is not active");
                    }
                    if (content.ownershipTransfers().stream().anyMatch(value -> value.objectId().equals(identity.objectId())
                            && ((value.status() == OwnershipTransferStatus.PENDING && now.isBefore(value.expiresAt()))
                                    || value.status() == OwnershipTransferStatus.ACCEPTED))) {
                        throw new IllegalStateException("world object already has an active transfer");
                    }
                    return replace(content, request);
                });
        return request;
    }

    public OwnershipTransferRequest accept(UUID requestId, SpeechActorRef actor,
                                           boolean operator, Instant now) throws IOException {
        requireTime(now);
        OwnershipTransferRequest request = find(requestId);
        if (request.status() != OwnershipTransferStatus.PENDING
                && request.status() != OwnershipTransferStatus.ACCEPTED) {
            throw new IllegalStateException("ownership transfer is not pending or accepted");
        }
        if (request.status() == OwnershipTransferStatus.PENDING
                && !now.isBefore(request.expiresAt())) {
            throw new IllegalStateException("ownership transfer is expired");
        }
        WorldObjectIdentity targetIdentity = new WorldObjectIdentity(
                request.objectId(), request.target(), request.expectedOwnershipRevision());
        requirePermission(actor, operator, targetIdentity, SpeechPermission.WORLD_OBJECT_TRANSFER, now);
        // Acceptance may have committed immediately before a server crash. Re-authorize and
        // return it so the caller can safely retry the completion/NBT phase.
        if (request.status() == OwnershipTransferStatus.ACCEPTED) return request;
        OwnershipTransferRequest accepted = withStatus(request, OwnershipTransferStatus.ACCEPTED);
        transaction.transact(actor, scope(targetIdentity), "ownership.transfer.accepted",
                requestId.toString(), transferDetails(accepted, Map.of()),
                content -> {
                    requireUnchanged(content, request);
                    ManagementAuthorization.require(content, actor, operator, scope(targetIdentity),
                            SpeechPermission.WORLD_OBJECT_TRANSFER, now);
                    return replace(content, accepted);
                });
        return accepted;
    }

    public OwnershipTransferRequest reject(UUID requestId, SpeechActorRef actor,
                                           boolean operator, Instant now, String reason) throws IOException {
        OwnershipTransferRequest request = requirePending(requestId, now);
        WorldObjectIdentity targetIdentity = new WorldObjectIdentity(
                request.objectId(), request.target(), request.expectedOwnershipRevision());
        requirePermission(actor, operator, targetIdentity, SpeechPermission.WORLD_OBJECT_TRANSFER, now);
        OwnershipTransferRequest rejected = withStatus(request, OwnershipTransferStatus.REJECTED);
        transaction.transact(actor, scope(targetIdentity), "ownership.transfer.rejected",
                requestId.toString(), transferDetails(rejected, optionalReason(reason)),
                content -> {
                    requireUnchanged(content, request);
                    ManagementAuthorization.require(content, actor, operator, scope(targetIdentity),
                            SpeechPermission.WORLD_OBJECT_TRANSFER, now);
                    return replace(content, rejected);
                });
        return rejected;
    }

    public OwnershipTransferRequest cancel(UUID requestId, SpeechActorRef actor,
                                           boolean operator, Instant now) throws IOException {
        OwnershipTransferRequest request = requireActive(requestId);
        WorldObjectIdentity sourceIdentity = new WorldObjectIdentity(
                request.objectId(), request.source(), request.expectedOwnershipRevision());
        requirePermission(actor, operator, sourceIdentity, SpeechPermission.WORLD_OBJECT_TRANSFER, now);
        OwnershipTransferRequest cancelled = withStatus(request, OwnershipTransferStatus.CANCELLED);
        transaction.transact(actor, scope(sourceIdentity), "ownership.transfer.cancelled",
                requestId.toString(), transferDetails(cancelled, Map.of()),
                content -> {
                    requireUnchanged(content, request);
                    ManagementAuthorization.require(content, actor, operator, scope(sourceIdentity),
                            SpeechPermission.WORLD_OBJECT_TRANSFER, now);
                    return replace(content, cancelled);
                });
        return cancelled;
    }

    public List<OwnershipTransferRequest> expireDue(SpeechActorRef systemActor, Instant now)
            throws IOException {
        requireTime(now);
        List<OwnershipTransferRequest> expired = stateSupplier.get().content().ownershipTransfers().stream()
                .filter(value -> value.status() == OwnershipTransferStatus.PENDING)
                .filter(value -> !now.isBefore(value.expiresAt()))
                .toList();
        List<OwnershipTransferRequest> results = new ArrayList<>();
        for (OwnershipTransferRequest request : expired) {
            OwnershipTransferRequest replacement = withStatus(request, OwnershipTransferStatus.EXPIRED);
            WorldObjectIdentity identity = new WorldObjectIdentity(
                    request.objectId(), request.source(), request.expectedOwnershipRevision());
            transaction.transact(systemActor, scope(identity), "ownership.transfer.expired",
                    request.requestId().toString(), transferDetails(replacement, Map.of()),
                    content -> {
                        requireUnchanged(content, request);
                        return replace(content, replacement);
                    });
            results.add(replacement);
        }
        return List.copyOf(results);
    }

    /** Commits the authoritative completion before the caller applies the returned identity to NBT. */
    public WorldObjectIdentity complete(UUID requestId, SpeechActorRef systemActor,
                                        WorldObjectIdentity currentIdentity, Instant now) throws IOException {
        requireTime(now);
        OwnershipTransferRequest request = find(requestId);
        if (request.status() != OwnershipTransferStatus.ACCEPTED) {
            throw new IllegalStateException("ownership transfer is not accepted");
        }
        validateCurrentIdentity(request, currentIdentity);
        WorldObjectIdentity transferred = currentIdentity.transfer(
                request.target(), request.expectedOwnershipRevision());
        OwnershipTransferRequest completed = withStatus(request, OwnershipTransferStatus.COMPLETED);
        List<Organization> checkedOrganizations = stateSupplier.get().content().organizations();
        transaction.transact(systemActor, scope(currentIdentity), "ownership.transfer.completed",
                requestId.toString(), transferDetails(completed,
                        Map.of("newOwnershipRevision", Long.toString(transferred.ownershipRevision()))),
                content -> {
                    requireUnchanged(content, request);
                    requireOrganizationContinuity(content, checkedOrganizations, request);
                    return replace(content, completed);
                });
        return transferred;
    }

    public WorldObjectIdentity completeWithOperatorOverride(
            UUID requestId,
            SpeechActorRef operatorActor,
            boolean operator,
            WorldObjectIdentity currentIdentity,
            Instant now,
            String reason
    ) throws IOException {
        requireTime(now);
        if (!operator) throw new SecurityException("operator authority is required");
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("operator override reason is required");
        }
        OwnershipTransferRequest request = requireActive(requestId);
        validateCurrentIdentity(request, currentIdentity);
        WorldObjectIdentity transferred = currentIdentity.transfer(
                request.target(), request.expectedOwnershipRevision());
        OwnershipTransferRequest completed = withStatus(request, OwnershipTransferStatus.COMPLETED);
        List<Organization> checkedOrganizations = stateSupplier.get().content().organizations();
        transaction.transact(operatorActor, GlobalAuthorizationScope.INSTANCE,
                "ownership.transfer.completed_with_op_override", requestId.toString(),
                transferDetails(completed, Map.of(
                        "newOwnershipRevision", Long.toString(transferred.ownershipRevision()),
                        "reason", reason.strip())), content -> {
                    requireUnchanged(content, request);
                    requireOrganizationContinuity(content, checkedOrganizations, request);
                    return replace(content, completed);
                });
        return transferred;
    }

    public List<OwnershipTransferRequest> completedFor(WorldObjectId objectId) {
        return stateSupplier.get().content().ownershipTransfers().stream()
                .filter(value -> value.objectId().equals(objectId))
                .filter(value -> value.status() == OwnershipTransferStatus.COMPLETED)
                .toList();
    }

    public List<OwnershipTransferRequest> visibleActive(
            SpeechActorRef actor, boolean operator, Instant now) {
        requireTime(now);
        return stateSupplier.get().content().ownershipTransfers().stream()
                .filter(value -> (value.status() == OwnershipTransferStatus.PENDING
                        && now.isBefore(value.expiresAt()))
                        || value.status() == OwnershipTransferStatus.ACCEPTED)
                .filter(value -> operator || canTransfer(actor, value.source(), value, now)
                        || canTransfer(actor, value.target(), value, now))
                .sorted(java.util.Comparator.comparing(OwnershipTransferRequest::createdAt)
                        .thenComparing(value -> value.requestId().toString()))
                .toList();
    }

    private boolean canTransfer(
            SpeechActorRef actor, WorldObjectOwner owner,
            OwnershipTransferRequest request, Instant now) {
        WorldObjectIdentity identity = new WorldObjectIdentity(
                request.objectId(), owner, request.expectedOwnershipRevision());
        try {
            return WorldObjectAccessPolicy.check(authorization, actor, false, identity,
                    SpeechPermission.WORLD_OBJECT_TRANSFER, now).allowed();
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private void requirePermission(SpeechActorRef actor, boolean operator,
                                   WorldObjectIdentity identity, SpeechPermission permission,
                                   Instant now) {
        SpeechAuthorizationDecision decision = WorldObjectAccessPolicy.check(
                authorization, actor, operator, identity, permission, now);
        if (!decision.allowed()) {
            throw new SecurityException(decision.code() + ": " + decision.message());
        }
    }

    private void requireTargetCanReceive(WorldObjectOwner target) {
        if (target.kind() != WorldObjectOwner.Kind.ORGANIZATION) return;
        Organization organization = stateSupplier.get().content().organizations().stream()
                .filter(value -> value.id().equals(target.organizationId().orElseThrow()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("target organization does not exist"));
        if (organization.status() != OrganizationStatus.ACTIVE) {
            throw new IllegalArgumentException("target organization is not active");
        }
    }

    private OwnershipTransferRequest requirePending(UUID requestId, Instant now) {
        requireTime(now);
        OwnershipTransferRequest request = find(requestId);
        if (request.status() != OwnershipTransferStatus.PENDING) {
            throw new IllegalStateException("ownership transfer is not pending");
        }
        if (!now.isBefore(request.expiresAt())) {
            throw new IllegalStateException("ownership transfer is expired");
        }
        return request;
    }

    private OwnershipTransferRequest requireActive(UUID requestId) {
        OwnershipTransferRequest request = find(requestId);
        if (request.status() != OwnershipTransferStatus.PENDING
                && request.status() != OwnershipTransferStatus.ACCEPTED) {
            throw new IllegalStateException("ownership transfer is not active");
        }
        return request;
    }

    private OwnershipTransferRequest find(UUID requestId) {
        if (requestId == null) throw new IllegalArgumentException("transfer request id is required");
        return stateSupplier.get().content().ownershipTransfers().stream()
                .filter(value -> value.requestId().equals(requestId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("ownership transfer does not exist"));
    }

    private static void validateCurrentIdentity(OwnershipTransferRequest request,
                                                WorldObjectIdentity currentIdentity) {
        if (currentIdentity == null
                || !currentIdentity.objectId().equals(request.objectId())
                || !currentIdentity.owner().equals(request.source())
                || currentIdentity.ownershipRevision() != request.expectedOwnershipRevision()) {
            throw new IllegalStateException("world object ownership changed after transfer request");
        }
    }

    private static OwnershipTransferRequest withStatus(
            OwnershipTransferRequest request, OwnershipTransferStatus status) {
        return new OwnershipTransferRequest(request.requestId(), request.objectId(),
                request.expectedOwnershipRevision(), request.source(), request.target(),
                request.initiatedBy(), request.createdAt(), request.expiresAt(), status);
    }

    private static void requireOrganizationContinuity(ManagementStateContent content, List<Organization> checked,
                                                      OwnershipTransferRequest request) {
        for (WorldObjectOwner owner : List.of(request.source(), request.target())) {
            if (owner.organizationId().isEmpty()) continue;
            OrganizationId id = owner.organizationId().orElseThrow();
            OrganizationStatus before = checked.stream().filter(value -> value.id().equals(id))
                    .map(Organization::status).findFirst().orElse(null);
            OrganizationStatus latest = content.organizations().stream().filter(value -> value.id().equals(id))
                    .map(Organization::status).findFirst().orElse(null);
            if (before != latest && latest != OrganizationStatus.ACTIVE) {
                throw new IllegalStateException("organization state changed during transfer completion");
            }
        }
    }

    private static void requireUnchanged(ManagementStateContent content, OwnershipTransferRequest expected) {
        if (content.ownershipTransfers().stream().noneMatch(expected::equals)) {
            throw new IllegalStateException("ownership transfer changed during operation");
        }
    }

    private static ManagementStateContent replace(ManagementStateContent content,
                                                  OwnershipTransferRequest replacement) {
        List<OwnershipTransferRequest> transfers = new ArrayList<>(content.ownershipTransfers());
        transfers.removeIf(value -> value.requestId().equals(replacement.requestId()));
        transfers.add(replacement);
        return new ManagementStateContent(content.organizations(), content.memberships(), content.grants(),
                transfers, content.catalog(), content.pronunciationDictionary());
    }

    private static WorldObjectAuthorizationScope scope(WorldObjectIdentity identity) {
        return new WorldObjectAuthorizationScope(identity.owner(), identity.objectId());
    }

    private static Map<String, String> transferDetails(
            OwnershipTransferRequest request, Map<String, String> additions) {
        java.util.LinkedHashMap<String, String> details = new java.util.LinkedHashMap<>();
        details.put("objectId", request.objectId().toString());
        details.put("source", ownerDescriptor(request.source()));
        details.put("target", ownerDescriptor(request.target()));
        details.put("expectedOwnershipRevision", Long.toString(request.expectedOwnershipRevision()));
        details.put("status", request.status().name());
        details.putAll(additions);
        return Map.copyOf(details);
    }

    private static Map<String, String> optionalReason(String reason) {
        return reason == null || reason.isBlank() ? Map.of() : Map.of("reason", reason.strip());
    }

    private static String ownerDescriptor(WorldObjectOwner owner) {
        return switch (owner.kind()) {
            case PERSONAL -> "personal:" + owner.playerId().orElseThrow();
            case ORGANIZATION -> "organization:" + owner.organizationId().orElseThrow();
            case PUBLIC -> "public";
        };
    }

    private static void requireTime(Instant now) {
        if (now == null) throw new IllegalArgumentException("operation time is required");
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




