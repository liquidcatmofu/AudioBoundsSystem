package io.github.liquidcatmofu.abs.authorization;

import java.util.Comparator;
import java.util.List;

public final class OwnershipTransferReconciler {
    private OwnershipTransferReconciler() {}

    public static WorldObjectIdentity reconcile(
            WorldObjectIdentity persistedIdentity,
            List<OwnershipTransferRequest> transfers
    ) {
        if (persistedIdentity == null) return null;
        if (transfers == null) throw new IllegalArgumentException("ownership transfers are required");
        WorldObjectIdentity current = persistedIdentity;
        List<OwnershipTransferRequest> completed = transfers.stream()
                .filter(value -> value.status() == OwnershipTransferStatus.COMPLETED)
                .filter(value -> value.objectId().equals(persistedIdentity.objectId()))
                .sorted(Comparator.comparingLong(OwnershipTransferRequest::expectedOwnershipRevision)
                        .thenComparing(OwnershipTransferRequest::createdAt)
                        .thenComparing(value -> value.requestId().toString()))
                .toList();
        boolean advanced;
        do {
            advanced = false;
            for (OwnershipTransferRequest transfer : completed) {
                if (transfer.expectedOwnershipRevision() == current.ownershipRevision()
                        && transfer.source().equals(current.owner())) {
                    current = current.transfer(
                            transfer.target(), transfer.expectedOwnershipRevision());
                    advanced = true;
                    break;
                }
            }
        } while (advanced);
        return current;
    }
}
