package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;
import java.util.UUID;

public record OwnershipTransferRequest(
        UUID requestId,
        WorldObjectId objectId,
        long expectedOwnershipRevision,
        WorldObjectOwner source,
        WorldObjectOwner target,
        SpeechActorRef initiatedBy,
        Instant createdAt,
        Instant expiresAt,
        OwnershipTransferStatus status
) {
    public OwnershipTransferRequest {
        if (requestId == null) throw new IllegalArgumentException("transfer request id is required");
        if (objectId == null) throw new IllegalArgumentException("transfer object id is required");
        if (expectedOwnershipRevision < 0) {
            throw new IllegalArgumentException("expected ownership revision must not be negative");
        }
        if (source == null || target == null) {
            throw new IllegalArgumentException("transfer source and target are required");
        }
        if (source.equals(target)) throw new IllegalArgumentException("transfer target must change ownership");
        if (initiatedBy == null) throw new IllegalArgumentException("transfer initiator is required");
        if (createdAt == null || expiresAt == null || !expiresAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("transfer expiry must be after creation");
        }
        if (status == null) throw new IllegalArgumentException("transfer status is required");
    }

    public boolean isExpiredAt(Instant instant) {
        if (instant == null) throw new IllegalArgumentException("instant is required");
        return status == OwnershipTransferStatus.PENDING && !instant.isBefore(expiresAt);
    }
}
