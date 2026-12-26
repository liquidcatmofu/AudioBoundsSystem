package io.github.liquidcatmofu.abs.authorization;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Compatibility facade and limit holder for the former ownership-transfer service name. The
 * detailed implementation is provided by the optional ABS Permissions addon through the
 * registered management session; without it every operation reports a feature diagnostic.
 */
public final class OwnershipTransferService implements OwnershipTransferOperations {
    public static final Duration DEFAULT_EXPIRY = Duration.ofHours(24);
    public static final Duration MAXIMUM_EXPIRY = Duration.ofDays(7);

    public OwnershipTransferService() {}

    public OwnershipTransferService(SpeechAuthorizationService ignored) {}

    private static OwnershipTransferOperations delegate() {
        SpeechAuthorizationServiceRegistry.requireFeature("transfer");
        return SpeechAuthorizationServiceRegistry.management().transfers();
    }

    public OwnershipTransferRequest request(SpeechActorRef actor, boolean operator,
                                            WorldObjectIdentity identity, WorldObjectOwner target,
                                            Instant now, Duration expiry) throws IOException {
        return delegate().request(actor, operator, identity, target, now, expiry);
    }

    public OwnershipTransferRequest accept(UUID requestId, SpeechActorRef actor, boolean operator,
                                           Instant now) throws IOException {
        return delegate().accept(requestId, actor, operator, now);
    }

    public OwnershipTransferRequest reject(UUID requestId, SpeechActorRef actor, boolean operator,
                                           Instant now, String reason) throws IOException {
        return delegate().reject(requestId, actor, operator, now, reason);
    }

    public OwnershipTransferRequest cancel(UUID requestId, SpeechActorRef actor, boolean operator,
                                           Instant now) throws IOException {
        return delegate().cancel(requestId, actor, operator, now);
    }

    public List<OwnershipTransferRequest> expireDue(SpeechActorRef systemActor, Instant now)
            throws IOException {
        return delegate().expireDue(systemActor, now);
    }

    public WorldObjectIdentity complete(UUID requestId, SpeechActorRef systemActor,
                                        WorldObjectIdentity currentIdentity, Instant now)
            throws IOException {
        return delegate().complete(requestId, systemActor, currentIdentity, now);
    }

    public WorldObjectIdentity completeWithOperatorOverride(UUID requestId,
                                                             SpeechActorRef operatorActor,
                                                             boolean operator,
                                                             WorldObjectIdentity currentIdentity,
                                                             Instant now, String reason)
            throws IOException {
        return delegate().completeWithOperatorOverride(requestId, operatorActor, operator,
                currentIdentity, now, reason);
    }

    public List<OwnershipTransferRequest> completedFor(WorldObjectId objectId) {
        if (SpeechAuthorizationServiceRegistry.capabilities().failed()) return List.of();
        if (SpeechAuthorizationServiceRegistry.detailedAuthorization()) return delegate().completedFor(objectId);
        return OwnershipTransferReconcilerCompat.completedFor(objectId);
    }

    public List<OwnershipTransferRequest> visibleActive(SpeechActorRef actor, boolean operator,
                                                        Instant now) {
        if (!SpeechAuthorizationServiceRegistry.detailedAuthorization()) return List.of();
        return delegate().visibleActive(actor, operator, now);
    }

    /** Read-only completed history remains available in standard mode for NBT reconciliation. */
    private static final class OwnershipTransferReconcilerCompat {
        static List<OwnershipTransferRequest> completedFor(WorldObjectId objectId) {
            return StandardManagementServices.INSTANCE.transfers().completedFor(objectId);
        }
    }
}
