package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.OwnershipTransferReconciler;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import io.github.liquidcatmofu.abs.blockentity.OwnedWorldObject;

public final class WorldObjectOwnershipReconciliation {
    private WorldObjectOwnershipReconciliation() {}

    public static void reconcile(OwnedWorldObject object) {
        if (object == null || object.getWorldObjectIdentity() == null
                || !ManagementState.isInitialized()) return;
        WorldObjectIdentity persisted = object.getWorldObjectIdentity();
        WorldObjectIdentity authoritative = OwnershipTransferReconciler.reconcile(
                persisted, ManagementState.snapshot().content().ownershipTransfers());
        if (!authoritative.equals(persisted)) {
            object.reconcileCommittedOwnership(authoritative);
        }
    }
}
