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
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Regressions for interleavings reproduced on HEAD 2b7317b before extraction. */
class ManagementAuthorizationRaceCharacterizationTest {
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final OrganizationId ORGANIZATION = new OrganizationId("metro_a");
    private static final UUID MANAGER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID TARGET = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final SpeechActorRef OPERATOR = SpeechActorRef.player(
            UUID.fromString("00000000-0000-0000-0000-000000000003"));

    @TempDir
    Path directory;

    private ManagementStateStore store;
    private PermissionsAuthorizationService authorization;
    private io.github.liquidcatmofu.abs.permissions.OrganizationManagementService ordinary;

    @BeforeEach
    void setUp() throws IOException {
        store = ManagementStateStore.open(directory, Clock.fixed(NOW, ZoneOffset.UTC));
        authorization = new PermissionsAuthorizationService(store::snapshot, Duration.ofSeconds(30));
        ordinary = new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(authorization, store::snapshot, store::transact);
        ordinary.create(OPERATOR, true, ORGANIZATION, "Metro A");
        ordinary.setMembership(OPERATOR, true, ORGANIZATION, MANAGER,
                Set.of(OrganizationRole.MANAGER), NOW);
    }

    @Test
    void rejectsMembershipWriteAfterManagerRevocation() throws IOException {
        io.github.liquidcatmofu.abs.permissions.OrganizationManagementService racing = new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(
                authorization, store::snapshot, (actor, scope, action, target, details, mutation) -> {
                    ordinary.removeMembership(OPERATOR, true, ORGANIZATION, MANAGER, NOW, "revoked");
                    assertFalse(authorization.check(authorization.issueHandle(
                            SpeechActorRef.player(MANAGER), scope, NOW),
                            SpeechPermission.MEMBERSHIP_MANAGE, NOW).allowed());
                    return store.transact(actor, scope, action, target, details, mutation);
                });

        long before = store.snapshot().revision();
        assertThrows(SecurityException.class, () -> racing.setMembership(SpeechActorRef.player(MANAGER), false,
                ORGANIZATION, TARGET, Set.of(OrganizationRole.BUILDER), NOW));

        assertEquals(List.of(), store.snapshot().content().memberships().stream()
                .map(OrganizationMembership::playerId).toList());
        assertEquals(before + 1, store.snapshot().revision());
        assertEquals("organization.membership.removed", store.snapshot().auditEvents()
                .get(store.snapshot().auditEvents().size() - 1).action());
        assertEquals(before + 1, store.snapshot().auditEvents().size());
        assertEquals(store.snapshot(), ManagementStateStore.open(directory).snapshot());
    }

    @Test
    void rejectsMembershipWriteAfterOrganizationArchive() throws IOException {
        io.github.liquidcatmofu.abs.permissions.OrganizationManagementService racing = new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(
                authorization, store::snapshot, (actor, scope, action, target, details, mutation) -> {
                    ordinary.archive(OPERATOR, true, ORGANIZATION, "closed during update");
                    assertEquals("ORGANIZATION_ARCHIVED", authorization.check(
                            authorization.issueHandle(SpeechActorRef.player(MANAGER), scope, NOW),
                            SpeechPermission.MEMBERSHIP_MANAGE, NOW).code());
                    return store.transact(actor, scope, action, target, details, mutation);
                });

        assertThrows(IllegalStateException.class, () -> racing.setMembership(SpeechActorRef.player(MANAGER), false,
                ORGANIZATION, TARGET, Set.of(OrganizationRole.BUILDER), NOW));

        assertEquals(OrganizationStatus.ARCHIVED, store.snapshot().content().organizations().get(0).status());
        assertEquals(3, store.snapshot().revision());
        assertEquals(3, store.snapshot().auditEvents().size());
        assertFalse(store.snapshot().content().memberships().stream()
                .anyMatch(membership -> membership.playerId().equals(TARGET)));
        assertEquals(store.snapshot(), ManagementStateStore.open(directory).snapshot());
    }

    @Test
    void rejectsMembershipWriteAfterGrantRevocation() throws IOException {
        SpeechActorRef integration = new SpeechActorRef(SpeechActorType.INTEGRATION, "test", "manager");
        AuthorizationGrant grant = new AuthorizationGrant(UUID.randomUUID(), integration,
                new OrganizationAuthorizationScope(ORGANIZATION), Set.of(SpeechPermission.MEMBERSHIP_MANAGE),
                NOW, java.util.Optional.of(NOW.plusSeconds(30)));
        store.transact(OPERATOR, GlobalAuthorizationScope.INSTANCE, "grant.created", "test", java.util.Map.of(),
                content -> new ManagementStateContent(content.organizations(), content.memberships(), List.of(grant),
                        content.ownershipTransfers(), content.catalog(), content.pronunciationDictionary()));
        java.util.concurrent.atomic.AtomicReference<ManagementStateSnapshot> predecessor = new java.util.concurrent.atomic.AtomicReference<>();
        io.github.liquidcatmofu.abs.permissions.OrganizationManagementService racing = new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(authorization, store::snapshot,
                (actor, scope, action, target, details, mutation) -> {
                    store.transact(OPERATOR, GlobalAuthorizationScope.INSTANCE, "grant.revoked", "test", java.util.Map.of(),
                            content -> new ManagementStateContent(content.organizations(), content.memberships(), List.of(),
                                    content.ownershipTransfers(), content.catalog(), content.pronunciationDictionary()));
                    predecessor.set(store.snapshot());
                    return store.transact(actor, scope, action, target, details, mutation);
                });
        assertThrows(SecurityException.class, () -> racing.setMembership(integration, false, ORGANIZATION,
                TARGET, Set.of(OrganizationRole.BUILDER), NOW));
        assertSame(predecessor.get(), store.snapshot());
        assertEquals(store.snapshot(), ManagementStateStore.open(directory).snapshot());
    }

    @Test
    void rejectsMembershipWriteAfterTombstoneAndRetainsItsAudit() throws IOException {
        java.util.concurrent.atomic.AtomicReference<ManagementStateSnapshot> predecessor = new java.util.concurrent.atomic.AtomicReference<>();
        io.github.liquidcatmofu.abs.permissions.OrganizationManagementService racing = new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(authorization, store::snapshot,
                (actor, scope, action, target, details, mutation) -> {
                    store.transact(OPERATOR, GlobalAuthorizationScope.INSTANCE, "organization.tombstoned", "test", java.util.Map.of(),
                            content -> new ManagementStateContent(List.of(new Organization(ORGANIZATION, "Metro A", OrganizationStatus.TOMBSTONED)),
                                    content.memberships(), content.grants(), content.ownershipTransfers(), content.catalog(), content.pronunciationDictionary()));
                    predecessor.set(store.snapshot());
                    return store.transact(actor, scope, action, target, details, mutation);
                });
        assertThrows(IllegalStateException.class, () -> racing.setMembership(SpeechActorRef.player(MANAGER), false,
                ORGANIZATION, TARGET, Set.of(OrganizationRole.BUILDER), NOW));
        assertSame(predecessor.get(), store.snapshot());
        assertEquals(store.snapshot(), ManagementStateStore.open(directory).snapshot());
    }

    @Test
    void concurrentCreateCannotReplaceFirstCommittedOrganization() throws IOException {
        OrganizationId other = new OrganizationId("metro_b");
        java.util.concurrent.atomic.AtomicReference<ManagementStateSnapshot> predecessor = new java.util.concurrent.atomic.AtomicReference<>();
        io.github.liquidcatmofu.abs.permissions.OrganizationManagementService racing = new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(authorization, store::snapshot,
                (actor, scope, action, target, details, mutation) -> {
                    ordinary.create(OPERATOR, true, other, "First company");
                    predecessor.set(store.snapshot());
                    return store.transact(actor, scope, action, target, details, mutation);
                });
        assertThrows(IllegalArgumentException.class, () -> racing.create(OPERATOR, true, other, "Second company"));
        assertSame(predecessor.get(), store.snapshot());
        assertEquals("First company", store.snapshot().content().organizations().stream()
                .filter(value -> value.id().equals(other)).findFirst().orElseThrow().displayName());
    }
}
