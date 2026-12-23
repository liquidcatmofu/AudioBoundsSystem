package io.github.liquidcatmofu.abs.authorization;
import io.github.liquidcatmofu.abs.permissions.PermissionsAuthorizationService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OwnershipTransferRaceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final OrganizationId ORG = new OrganizationId("metro_a");
    private final UUID ownerId = UUID.randomUUID();
    private final UUID managerId = UUID.randomUUID();
    private final SpeechActorRef owner = SpeechActorRef.player(ownerId);
    private final SpeechActorRef manager = SpeechActorRef.player(managerId);
    private final WorldObjectIdentity identity = WorldObjectIdentity.placedBy(ownerId);
    @TempDir Path directory;
    private ManagementStateStore store;
    private PermissionsAuthorizationService authorization;
    private io.github.liquidcatmofu.abs.permissions.OwnershipTransferService ordinary;
    private ManagementStateSnapshot predecessor;

    @BeforeEach void setUp() throws IOException {
        store = ManagementStateStore.open(directory, Clock.fixed(NOW, ZoneOffset.UTC));
        authorization = new PermissionsAuthorizationService(store::snapshot, Duration.ofSeconds(30));
        io.github.liquidcatmofu.abs.permissions.OrganizationManagementService organizations = new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(authorization, store::snapshot, store::transact);
        organizations.create(owner, true, ORG, "Metro A");
        organizations.setMembership(owner, true, ORG, managerId, Set.of(OrganizationRole.MANAGER), NOW);
        ordinary = new io.github.liquidcatmofu.abs.permissions.OwnershipTransferService(authorization, store::snapshot, store::transact);
    }
    private OwnershipTransferRequest request() throws IOException {
        return ordinary.request(owner, false, identity, WorldObjectOwner.organization(ORG), NOW, Duration.ofMinutes(1));
    }
    private io.github.liquidcatmofu.abs.permissions.OwnershipTransferService racing(BeforeCommit before) {
        return new io.github.liquidcatmofu.abs.permissions.OwnershipTransferService(authorization, store::snapshot, (actor, scope, action, target, details, mutation) -> {
            before.run();
            predecessor = store.snapshot();
            return store.transact(actor, scope, action, target, details, mutation);
        });
    }
    private void unchanged() throws IOException {
        assertSame(predecessor, store.snapshot());
        assertEquals(predecessor, ManagementStateStore.open(directory).snapshot());
    }
    @Test void acceptanceIsRejectedAfterManagerRevocation() throws IOException {
        OwnershipTransferRequest request = request();
        io.github.liquidcatmofu.abs.permissions.OwnershipTransferService racing = racing(() -> new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(authorization, store::snapshot, store::transact)
                .removeMembership(owner, true, ORG, managerId, NOW, "revoked"));
        assertThrows(SecurityException.class, () -> racing.accept(request.requestId(), manager, false, NOW));
        unchanged();
    }
    @Test void acceptanceCannotOverwriteConcurrentCancellation() throws IOException {
        OwnershipTransferRequest request = request();
        io.github.liquidcatmofu.abs.permissions.OwnershipTransferService racing = racing(() -> ordinary.cancel(request.requestId(), owner, false, NOW));
        assertThrows(IllegalStateException.class, () -> racing.accept(request.requestId(), manager, false, NOW));
        unchanged();
    }
    @Test void completionCannotOverwriteConcurrentCancellation() throws IOException {
        OwnershipTransferRequest request = request();
        ordinary.accept(request.requestId(), manager, false, NOW);
        io.github.liquidcatmofu.abs.permissions.OwnershipTransferService racing = racing(() -> ordinary.cancel(request.requestId(), owner, false, NOW));
        assertThrows(IllegalStateException.class, () -> racing.complete(request.requestId(), owner, identity, NOW));
        unchanged();
    }
    @Test void requestCannotOverwriteAnotherActiveRequest() throws IOException {
        io.github.liquidcatmofu.abs.permissions.OwnershipTransferService racing = racing(this::request);
        assertThrows(IllegalStateException.class, () -> racing.request(owner, false, identity,
                WorldObjectOwner.organization(ORG), NOW, Duration.ofMinutes(1)));
        unchanged();
    }
    @Test void expiryCannotOverwriteConcurrentAcceptance() throws IOException {
        OwnershipTransferRequest request = request();
        io.github.liquidcatmofu.abs.permissions.OwnershipTransferService racing = racing(() -> ordinary.accept(request.requestId(), manager, false, NOW));
        assertThrows(IllegalStateException.class, () -> racing.expireDue(owner, NOW.plusSeconds(60)));
        unchanged();
    }
    @Test void completionRejectsInterveningArchiveOfTargetOrganization() throws IOException {
        OwnershipTransferRequest request = request();
        ordinary.accept(request.requestId(), manager, false, NOW);
        io.github.liquidcatmofu.abs.permissions.OwnershipTransferService racing = racing(() -> new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(authorization, store::snapshot, store::transact)
                .archive(owner, true, ORG, "closed"));
        assertThrows(IllegalStateException.class, () -> racing.complete(request.requestId(), owner, identity, NOW));
        unchanged();
    }
    @Test void unrelatedOrganizationChangeDoesNotRejectValidCompletion() throws IOException {
        OwnershipTransferRequest request = request();
        ordinary.accept(request.requestId(), manager, false, NOW);
        io.github.liquidcatmofu.abs.permissions.OwnershipTransferService racing = racing(() -> new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(authorization, store::snapshot, store::transact)
                .create(owner, true, new OrganizationId("metro_b"), "Another organization"));
        WorldObjectIdentity completed = racing.complete(request.requestId(), owner, identity, NOW);
        assertEquals(WorldObjectOwner.organization(ORG), completed.owner());
        assertEquals(predecessor.revision() + 1, store.snapshot().revision());
    }
    @FunctionalInterface private interface BeforeCommit { void run() throws IOException; }
}
