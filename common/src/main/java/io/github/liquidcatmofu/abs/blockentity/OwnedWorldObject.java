package io.github.liquidcatmofu.abs.blockentity;

import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;

public interface OwnedWorldObject {
    WorldObjectIdentity getWorldObjectIdentity();

    void reconcileCommittedOwnership(WorldObjectIdentity identity);
}
