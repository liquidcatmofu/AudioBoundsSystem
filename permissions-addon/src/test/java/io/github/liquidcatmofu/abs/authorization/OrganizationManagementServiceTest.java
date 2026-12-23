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
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrganizationManagementServiceTest {
    private static final Instant NOW = Instant.parse("2026-08-05T00:00:00Z");
    private static final OrganizationId ORGANIZATION_ID = new OrganizationId("metro_a");
    private static final SpeechActorRef OPERATOR = new SpeechActorRef(
            SpeechActorType.PLAYER, UUID.randomUUID().toString(), "server-operator");

    @TempDir
    Path temporaryDirectory;

    private ManagementStateStore store;
    private io.github.liquidcatmofu.abs.permissions.OrganizationManagementService organizations;

    @BeforeEach
    void setUp() throws IOException {
        store = ManagementStateStore.open(
                temporaryDirectory, Clock.fixed(NOW, ZoneOffset.UTC));
        PermissionsAuthorizationService authorization = new PermissionsAuthorizationService(
                store::snapshot, Duration.ofSeconds(30));
        organizations = new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(
                authorization, store::snapshot, store::transact);
    }

    @Test
    void operatorCreatesOrganizationAndAuditEvent() throws IOException {
        Organization created = organizations.create(
                OPERATOR, true, ORGANIZATION_ID, "Metro A");

        assertEquals(OrganizationStatus.ACTIVE, created.status());
        assertEquals(created, store.snapshot().content().organizations().get(0));
        assertTrue(store.snapshot().auditEvents().stream()
                .anyMatch(event -> event.action().equals("organization.created")));
    }

    @Test
    void organizationIdCannotBeReusedAfterArchive() throws IOException {
        organizations.create(OPERATOR, true, ORGANIZATION_ID, "Metro A");
        organizations.archive(OPERATOR, true, ORGANIZATION_ID, "company dissolved");

        assertThrows(IllegalArgumentException.class, () -> organizations.create(
                OPERATOR, true, ORGANIZATION_ID, "New Metro A"));
        assertEquals(OrganizationStatus.ARCHIVED,
                store.snapshot().content().organizations().get(0).status());
    }

    @Test
    void managerCanGrantMembershipButOrdinaryMemberCannot() throws IOException {
        organizations.create(OPERATOR, true, ORGANIZATION_ID, "Metro A");
        UUID managerId = UUID.randomUUID();
        UUID builderId = UUID.randomUUID();
        organizations.setMembership(OPERATOR, true, ORGANIZATION_ID,
                managerId, Set.of(OrganizationRole.MANAGER), NOW);

        OrganizationMembership builder = organizations.setMembership(
                SpeechActorRef.player(managerId), false, ORGANIZATION_ID,
                builderId, Set.of(OrganizationRole.BUILDER), NOW);

        assertEquals(Set.of(OrganizationRole.BUILDER), builder.roles());
        assertThrows(SecurityException.class, () -> organizations.setMembership(
                SpeechActorRef.player(builderId), false, ORGANIZATION_ID,
                UUID.randomUUID(), Set.of(OrganizationRole.VIEWER), NOW));

        assertEquals(2, organizations.listMemberships(
                SpeechActorRef.player(managerId), false, ORGANIZATION_ID, NOW).size());
        assertThrows(SecurityException.class, () -> organizations.listMemberships(
                SpeechActorRef.player(builderId), false, ORGANIZATION_ID, NOW));
    }

    @Test
    void archivedOrganizationRejectsMembershipChanges() throws IOException {
        organizations.create(OPERATOR, true, ORGANIZATION_ID, "Metro A");
        organizations.archive(OPERATOR, true, ORGANIZATION_ID, "company dissolved");

        assertThrows(IllegalStateException.class, () -> organizations.setMembership(
                OPERATOR, true, ORGANIZATION_ID, UUID.randomUUID(),
                Set.of(OrganizationRole.MANAGER), NOW));
    }

    @Test
    void createAndArchiveRequireOperatorAuthority() throws IOException {
        assertThrows(SecurityException.class, () -> organizations.create(
                OPERATOR, false, ORGANIZATION_ID, "Metro A"));
        organizations.create(OPERATOR, true, ORGANIZATION_ID, "Metro A");

        assertThrows(SecurityException.class, () -> organizations.archive(
                OPERATOR, false, ORGANIZATION_ID, "not allowed"));
    }
}
