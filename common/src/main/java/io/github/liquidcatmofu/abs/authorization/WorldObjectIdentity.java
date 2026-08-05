package io.github.liquidcatmofu.abs.authorization;

import java.util.UUID;

public record WorldObjectIdentity(
        WorldObjectId objectId,
        WorldObjectOwner owner,
        long ownershipRevision
) {
    public WorldObjectIdentity {
        if (objectId == null) throw new IllegalArgumentException("world object id is required");
        if (owner == null) throw new IllegalArgumentException("world object owner is required");
        if (ownershipRevision < 0) {
            throw new IllegalArgumentException("ownership revision must not be negative");
        }
    }

    public static WorldObjectIdentity placedBy(UUID playerId) {
        return placed(WorldObjectOwner.personal(playerId));
    }

    public static WorldObjectIdentity placed(WorldObjectOwner owner) {
        return new WorldObjectIdentity(WorldObjectId.create(), owner, 0);
    }

    public WorldObjectIdentity transfer(WorldObjectOwner target, long expectedRevision) {
        if (expectedRevision != ownershipRevision) {
            throw new IllegalStateException("ownership revision does not match");
        }
        if (target == null || target.equals(owner)) {
            throw new IllegalArgumentException("ownership transfer must change the owner");
        }
        return new WorldObjectIdentity(objectId, target, Math.addExact(ownershipRevision, 1));
    }
}
