package io.github.liquidcatmofu.abs.authorization;
import io.github.liquidcatmofu.abs.permissions.PermissionsAuthorizationService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnershipTransferServiceTest {
    private static final Instant NOW = Instant.parse("2026-08-05T00:00:00Z");
    private static final OrganizationId ORGANIZATION_ID = new OrganizationId("metro_a");
    private static final SpeechActorRef SYSTEM = new SpeechActorRef(
            SpeechActorType.SYSTEM, "abs-test", "ownership-transfer");

    @TempDir
    Path temporaryDirectory;

    private ManagementStateStore store;
    private io.github.liquidcatmofu.abs.permissions.OwnershipTransferService transfers;
    private UUID sourcePlayerId;
    private UUID managerPlayerId;
    private WorldObjectIdentity identity;

    @BeforeEach
    void setUp() throws IOException {
        store = ManagementStateStore.open(
                temporaryDirectory, Clock.fixed(NOW, ZoneOffset.UTC));
        sourcePlayerId = UUID.randomUUID();
        managerPlayerId = UUID.randomUUID();
        identity = WorldObjectIdentity.placedBy(sourcePlayerId);
        Organization organization = new Organization(
                ORGANIZATION_ID, "Metro A", OrganizationStatus.ACTIVE);
        OrganizationMembership manager = new OrganizationMembership(
                ORGANIZATION_ID, managerPlayerId, Set.of(OrganizationRole.MANAGER));
        store.transact(SYSTEM, GlobalAuthorizationScope.INSTANCE,
                "test.bootstrap", "management", Map.of(), content ->
                        new ManagementStateContent(List.of(organization), List.of(manager),
                                content.grants(), content.ownershipTransfers(),
                                content.catalog(), content.pronunciationDictionary()));
        PermissionsAuthorizationService authorization = new PermissionsAuthorizationService(
                store::snapshot, Duration.ofSeconds(30));
        transfers = new io.github.liquidcatmofu.abs.permissions.OwnershipTransferService(
                authorization, store::snapshot, store::transact);
    }

    @Test
    void acceptedTransferCommitsCompletionBeforeReturningIncrementedIdentity() throws IOException {
        OwnershipTransferRequest request = transfers.request(
                SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.organization(ORGANIZATION_ID), NOW,
                io.github.liquidcatmofu.abs.permissions.OwnershipTransferService.DEFAULT_EXPIRY);
        transfers.accept(request.requestId(), SpeechActorRef.player(managerPlayerId), false, NOW);

        WorldObjectIdentity transferred = transfers.complete(
                request.requestId(), SYSTEM, identity, NOW);

        assertEquals(identity.objectId(), transferred.objectId());
        assertEquals(ORGANIZATION_ID, transferred.owner().organizationId().orElseThrow());
        assertEquals(1, transferred.ownershipRevision());
        assertEquals(OwnershipTransferStatus.COMPLETED,
                transfer(request.requestId()).status());
        assertTrue(store.snapshot().auditEvents().stream()
                .anyMatch(event -> event.action().equals("ownership.transfer.completed")));
    }

    @Test
    void acceptedTransferCanResumeWithoutWritingDuplicateAcceptance() throws IOException {
        OwnershipTransferRequest request = transfers.request(
                SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.organization(ORGANIZATION_ID), NOW,
                io.github.liquidcatmofu.abs.permissions.OwnershipTransferService.DEFAULT_EXPIRY);
        transfers.accept(request.requestId(), SpeechActorRef.player(managerPlayerId), false, NOW);
        long acceptedRevision = store.snapshot().revision();

        OwnershipTransferRequest resumed = transfers.accept(
                request.requestId(), SpeechActorRef.player(managerPlayerId), false, NOW.plusSeconds(1));

        assertEquals(OwnershipTransferStatus.ACCEPTED, resumed.status());
        assertEquals(acceptedRevision, store.snapshot().revision());
    }

    @Test
    void targetAcceptanceRequiresTheTargetOwnerAuthority() throws IOException {
        OwnershipTransferRequest request = transfers.request(
                SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.organization(ORGANIZATION_ID), NOW, Duration.ofHours(1));

        assertThrows(SecurityException.class, () -> transfers.accept(
                request.requestId(), SpeechActorRef.player(UUID.randomUUID()), false, NOW));
        assertEquals(OwnershipTransferStatus.PENDING, transfer(request.requestId()).status());
    }

    @Test
    void completionRejectsStaleOwnershipRevisionWithoutWriting() throws IOException {
        OwnershipTransferRequest request = transfers.request(
                SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.organization(ORGANIZATION_ID), NOW, Duration.ofHours(1));
        transfers.accept(request.requestId(), SpeechActorRef.player(managerPlayerId), false, NOW);
        long revisionBefore = store.snapshot().revision();
        WorldObjectIdentity changed = new WorldObjectIdentity(
                identity.objectId(), identity.owner(), identity.ownershipRevision() + 1);

        assertThrows(IllegalStateException.class, () -> transfers.complete(
                request.requestId(), SYSTEM, changed, NOW));
        assertEquals(revisionBefore, store.snapshot().revision());
        assertEquals(OwnershipTransferStatus.ACCEPTED, transfer(request.requestId()).status());
    }

    @Test
    void expiryIsPersistedAndCannotBeAccepted() throws IOException {
        OwnershipTransferRequest request = transfers.request(
                SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.organization(ORGANIZATION_ID), NOW, Duration.ofMinutes(1));

        assertThrows(IllegalStateException.class, () -> transfers.accept(
                request.requestId(), SpeechActorRef.player(managerPlayerId), false,
                NOW.plusSeconds(60)));
        List<OwnershipTransferRequest> expired = transfers.expireDue(
                SYSTEM, NOW.plusSeconds(60));

        assertEquals(List.of(OwnershipTransferStatus.EXPIRED),
                expired.stream().map(OwnershipTransferRequest::status).toList());
        assertEquals(OwnershipTransferStatus.EXPIRED, transfer(request.requestId()).status());
    }

    @Test
    void expiredPendingRequestDoesNotBlockAReplacementRequestOrAppearActive() throws IOException {
        transfers.request(SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.organization(ORGANIZATION_ID), NOW, Duration.ofMinutes(1));
        Instant later = NOW.plusSeconds(60);

        assertTrue(transfers.visibleActive(
                SpeechActorRef.player(sourcePlayerId), false, later).isEmpty());
        OwnershipTransferRequest replacement = transfers.request(
                SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.publicOwnership(), later, Duration.ofHours(1));

        assertEquals(WorldObjectOwner.Kind.PUBLIC, replacement.target().kind());
    }

    @Test
    void operatorOverrideRequiresAuthorityAndNonblankReason() throws IOException {
        OwnershipTransferRequest request = transfers.request(
                SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.publicOwnership(), NOW, Duration.ofHours(1));

        assertThrows(SecurityException.class, () -> transfers.completeWithOperatorOverride(
                request.requestId(), SYSTEM, false, identity, NOW, "recovery"));
        assertThrows(IllegalArgumentException.class, () -> transfers.completeWithOperatorOverride(
                request.requestId(), SYSTEM, true, identity, NOW, " "));

        WorldObjectIdentity transferred = transfers.completeWithOperatorOverride(
                request.requestId(), SYSTEM, true, identity, NOW, "emergency recovery");
        assertEquals(WorldObjectOwner.Kind.PUBLIC, transferred.owner().kind());
        SpeechAuditEvent event = store.snapshot().auditEvents().get(
                store.snapshot().auditEvents().size() - 1);
        assertEquals("ownership.transfer.completed_with_op_override", event.action());
        assertEquals("emergency recovery", event.details().get("reason"));
    }

    @Test
    void onlyOneActiveRequestMayExistForAnObject() throws IOException {
        transfers.request(SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.organization(ORGANIZATION_ID), NOW, Duration.ofHours(1));

        assertThrows(IllegalStateException.class, () -> transfers.request(
                SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.publicOwnership(), NOW, Duration.ofHours(1)));
    }

    @Test
    void activeRequestListIsVisibleOnlyToSourceTargetOrOperator() throws IOException {
        OwnershipTransferRequest request = transfers.request(
                SpeechActorRef.player(sourcePlayerId), false, identity,
                WorldObjectOwner.organization(ORGANIZATION_ID), NOW, Duration.ofHours(1));

        assertEquals(List.of(request), transfers.visibleActive(
                SpeechActorRef.player(sourcePlayerId), false, NOW));
        assertEquals(List.of(request), transfers.visibleActive(
                SpeechActorRef.player(managerPlayerId), false, NOW));
        assertTrue(transfers.visibleActive(
                SpeechActorRef.player(UUID.randomUUID()), false, NOW).isEmpty());
        assertEquals(List.of(request), transfers.visibleActive(
                SpeechActorRef.player(UUID.randomUUID()), true, NOW));
    }

    private OwnershipTransferRequest transfer(UUID requestId) {
        return store.snapshot().content().ownershipTransfers().stream()
                .filter(value -> value.requestId().equals(requestId))
                .findFirst().orElseThrow();
    }
}
