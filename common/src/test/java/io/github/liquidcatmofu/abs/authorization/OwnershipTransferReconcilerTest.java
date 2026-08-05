package io.github.liquidcatmofu.abs.authorization;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OwnershipTransferReconcilerTest {
    private static final Instant NOW = Instant.parse("2026-08-05T00:00:00Z");
    private static final SpeechActorRef SYSTEM = new SpeechActorRef(
            SpeechActorType.SYSTEM, "test", "reconciler");

    @Test
    void reappliesOneOrMoreCommittedTransfersAfterAnNbtWriteGap() {
        WorldObjectIdentity personal = WorldObjectIdentity.placedBy(UUID.randomUUID());
        WorldObjectOwner organization = WorldObjectOwner.organization(new OrganizationId("metro_a"));
        WorldObjectOwner publicOwner = WorldObjectOwner.publicOwnership();
        OwnershipTransferRequest first = completed(
                personal, organization, 0, NOW);
        WorldObjectIdentity organizationIdentity = personal.transfer(organization, 0);
        OwnershipTransferRequest second = completed(
                organizationIdentity, publicOwner, 1, NOW.plusSeconds(1));

        WorldObjectIdentity reconciled = OwnershipTransferReconciler.reconcile(
                personal, List.of(second, first));

        assertEquals(personal.objectId(), reconciled.objectId());
        assertEquals(publicOwner, reconciled.owner());
        assertEquals(2, reconciled.ownershipRevision());
    }

    @Test
    void ignoresUncommittedStaleAndUnrelatedRequests() {
        WorldObjectIdentity identity = WorldObjectIdentity.placedBy(UUID.randomUUID());
        OwnershipTransferRequest pending = new OwnershipTransferRequest(
                UUID.randomUUID(), identity.objectId(), 0, identity.owner(),
                WorldObjectOwner.publicOwnership(), SYSTEM, NOW, NOW.plusSeconds(60),
                OwnershipTransferStatus.PENDING);
        WorldObjectIdentity other = WorldObjectIdentity.placedBy(UUID.randomUUID());
        OwnershipTransferRequest unrelated = completed(
                other, WorldObjectOwner.publicOwnership(), 0, NOW);

        assertEquals(identity, OwnershipTransferReconciler.reconcile(
                identity, List.of(pending, unrelated)));
    }

    private static OwnershipTransferRequest completed(
            WorldObjectIdentity source,
            WorldObjectOwner target,
            long expectedRevision,
            Instant createdAt
    ) {
        return new OwnershipTransferRequest(UUID.randomUUID(), source.objectId(), expectedRevision,
                source.owner(), target, SYSTEM, createdAt, createdAt.plusSeconds(60),
                OwnershipTransferStatus.COMPLETED);
    }
}
