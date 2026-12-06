package io.github.liquidcatmofu.abs.authorization;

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
    private DefaultSpeechAuthorizationService authorization;
    private OrganizationManagementService ordinary;

    @BeforeEach
    void setUp() throws IOException {
        store = ManagementStateStore.open(directory, Clock.fixed(NOW, ZoneOffset.UTC));
        authorization = new DefaultSpeechAuthorizationService(store::snapshot, Duration.ofSeconds(30));
        ordinary = new OrganizationManagementService(authorization, store::snapshot, store::transact);
        ordinary.create(OPERATOR, true, ORGANIZATION, "Metro A");
        ordinary.setMembership(OPERATOR, true, ORGANIZATION, MANAGER,
                Set.of(OrganizationRole.MANAGER), NOW);
    }

    @Test
    void rejectsMembershipWriteAfterManagerRevocation() throws IOException {
        OrganizationManagementService racing = new OrganizationManagementService(
                authorization, store::snapshot, (actor, scope, action, target, details, mutation) -> {
                    ordinary.removeMembership(OPERATOR, true, ORGANIZATION, MANAGER, NOW, "revoked");
                    assertFalse(authorization.check(authorization.issueHandle(
                            SpeechActorRef.player(MANAGER), scope, NOW),
                            SpeechPermission.MEMBERSHIP_MANAGE, NOW).allowed());
                    return store.transact(actor, scope, action, target, details, mutation);
                });

        long before = store.snapshot().revision();
        assertThrows(RuntimeException.class, () -> racing.setMembership(SpeechActorRef.player(MANAGER), false,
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
        OrganizationManagementService racing = new OrganizationManagementService(
                authorization, store::snapshot, (actor, scope, action, target, details, mutation) -> {
                    ordinary.archive(OPERATOR, true, ORGANIZATION, "closed during update");
                    assertEquals("ORGANIZATION_ARCHIVED", authorization.check(
                            authorization.issueHandle(SpeechActorRef.player(MANAGER), scope, NOW),
                            SpeechPermission.MEMBERSHIP_MANAGE, NOW).code());
                    return store.transact(actor, scope, action, target, details, mutation);
                });

        assertThrows(RuntimeException.class, () -> racing.setMembership(SpeechActorRef.player(MANAGER), false,
                ORGANIZATION, TARGET, Set.of(OrganizationRole.BUILDER), NOW));

        assertEquals(OrganizationStatus.ARCHIVED, store.snapshot().content().organizations().get(0).status());
        assertEquals(3, store.snapshot().revision());
        assertEquals(3, store.snapshot().auditEvents().size());
        assertFalse(store.snapshot().content().memberships().stream()
                .anyMatch(membership -> membership.playerId().equals(TARGET)));
        assertEquals(store.snapshot(), ManagementStateStore.open(directory).snapshot());
    }
}
