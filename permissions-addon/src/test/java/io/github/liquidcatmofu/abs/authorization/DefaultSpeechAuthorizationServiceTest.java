package io.github.liquidcatmofu.abs.authorization;
import io.github.liquidcatmofu.abs.permissions.PermissionsAuthorizationService;

import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DefaultSpeechAuthorizationServiceTest {
    private static final Instant NOW = Instant.parse("2026-08-04T02:00:00Z");
    private static final OrganizationId ORGANIZATION_ID = new OrganizationId("metro_a");
    private static final SpeechAuthorizationScope PUBLIC_SCOPE =
            new SpeechAuthorizationScope(SpeechScope.publicScope());
    private static final SpeechAuthorizationScope ORGANIZATION_SCOPE =
            new SpeechAuthorizationScope(SpeechScope.organization(ORGANIZATION_ID));

    @TempDir
    Path temporary;

    @AfterEach
    void resetWorldOwnershipConfig() {
        WorldOwnershipConfig.reset();
    }

    @Test
    void anonymousPublicHandleCanResolveApprovedSpeechButCannotSynthesize() {
        PermissionsAuthorizationService service = service(emptyState());
        SpeechAccessHandle handle = service.issueHandle(
                SpeechActorRef.anonymous("cc_tweaked"), PUBLIC_SCOPE, NOW);

        assertTrue(service.check(handle, SpeechPermission.SPEECH_VIEW, NOW).allowed());
        assertTrue(service.check(handle, SpeechPermission.SPEECH_RESOLVE_APPROVED, NOW).allowed());
        assertFalse(service.check(handle, SpeechPermission.SPEECH_SYNTHESIZE, NOW).allowed());
    }

    @Test
    void membershipRolesAreReevaluatedForEveryOperation() {
        UUID playerId = UUID.randomUUID();
        Organization organization = organization(OrganizationStatus.ACTIVE);
        OrganizationMembership membership = new OrganizationMembership(
                ORGANIZATION_ID, playerId, Set.of(OrganizationRole.VIEWER));
        AtomicReference<ManagementStateSnapshot> state = new AtomicReference<>(
                snapshot(List.of(organization), List.of(membership), List.of()));
        PermissionsAuthorizationService service = service(state);
        SpeechAccessHandle handle = service.issueHandle(SpeechActorRef.player(playerId), ORGANIZATION_SCOPE, NOW);

        assertTrue(service.check(handle, SpeechPermission.SPEECH_RESOLVE_APPROVED, NOW).allowed());
        assertFalse(service.check(handle, SpeechPermission.SPEECH_SYNTHESIZE, NOW).allowed());

        state.set(snapshot(List.of(organization), List.of(), List.of()));
        assertFalse(service.check(handle, SpeechPermission.SPEECH_RESOLVE_APPROVED, NOW).allowed());
    }

    @Test
    void archivedOrganizationAllowsPreparedResolutionButDeniesNewSynthesis() {
        UUID playerId = UUID.randomUUID();
        OrganizationMembership membership = new OrganizationMembership(
                ORGANIZATION_ID, playerId, Set.of(OrganizationRole.MANAGER));
        PermissionsAuthorizationService service = service(snapshot(
                List.of(organization(OrganizationStatus.ARCHIVED)), List.of(membership), List.of()));
        SpeechAccessHandle handle = service.issueHandle(SpeechActorRef.player(playerId), ORGANIZATION_SCOPE, NOW);

        assertTrue(service.check(handle, SpeechPermission.SPEECH_RESOLVE_APPROVED, NOW).allowed());
        assertEquals("ORGANIZATION_ARCHIVED",
                service.check(handle, SpeechPermission.SPEECH_SYNTHESIZE, NOW).code());
        assertEquals("ORGANIZATION_ARCHIVED",
                service.check(handle, SpeechPermission.PRONUNCIATION_EDIT, NOW).code());
    }

    @Test
    void ordinaryHandlesAreNotIssuedForUnknownOrTombstonedOrganizations() {
        SpeechActorRef player = SpeechActorRef.player(UUID.randomUUID());

        assertThrows(SecurityException.class, () -> service(emptyState())
                .issueHandle(player, ORGANIZATION_SCOPE, NOW));
        assertThrows(SecurityException.class, () -> service(snapshot(
                        List.of(organization(OrganizationStatus.TOMBSTONED)), List.of(), List.of()))
                .issueHandle(player, ORGANIZATION_SCOPE, NOW));
    }

    @Test
    void automationNeedsAnExplicitNarrowGrant() {
        SpeechActorRef automation = new SpeechActorRef(
                SpeechActorType.AUTOMATION, "abs-world-object", UUID.randomUUID().toString());
        AuthorizationGrant grant = new AuthorizationGrant(
                UUID.randomUUID(), automation, ORGANIZATION_SCOPE,
                Set.of(SpeechPermission.SPEECH_RESOLVE_APPROVED), NOW.minusSeconds(1),
                Optional.of(NOW.plusSeconds(60)));
        PermissionsAuthorizationService service = service(snapshot(
                List.of(organization(OrganizationStatus.ACTIVE)), List.of(), List.of(grant)));
        SpeechAccessHandle handle = service.issueHandle(automation, ORGANIZATION_SCOPE, NOW);

        assertTrue(service.check(handle, SpeechPermission.SPEECH_RESOLVE_APPROVED, NOW).allowed());
        assertFalse(service.check(handle, SpeechPermission.SPEECH_SYNTHESIZE, NOW).allowed());
    }

    @Test
    void foreignAndExpiredHandlesFailClosed() {
        PermissionsAuthorizationService first = service(emptyState());
        PermissionsAuthorizationService second = service(emptyState());
        SpeechAccessHandle handle = first.issueHandle(
                SpeechActorRef.anonymous("test"), PUBLIC_SCOPE, NOW);

        assertEquals("ACCESS_HANDLE_FOREIGN",
                second.check(handle, SpeechPermission.SPEECH_VIEW, NOW).code());
        assertEquals("ACCESS_HANDLE_EXPIRED",
                first.check(handle, SpeechPermission.SPEECH_VIEW, NOW.plusSeconds(30)).code());
    }

    @Test
    void cancellationAllowsSubmittingActorManagerOrOperatorOnly() {
        UUID submitterId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        SpeechActorRef submitter = SpeechActorRef.player(submitterId);
        ManagementStateSnapshot state = snapshot(
                List.of(organization(OrganizationStatus.ACTIVE)),
                List.of(new OrganizationMembership(
                        ORGANIZATION_ID, managerId, Set.of(OrganizationRole.MANAGER))), List.of());
        PermissionsAuthorizationService service = service(state);

        SpeechAccessHandle submitterHandle = service.issueHandle(submitter, ORGANIZATION_SCOPE, NOW);
        SpeechAccessHandle managerHandle = service.issueHandle(
                SpeechActorRef.player(managerId), ORGANIZATION_SCOPE, NOW);
        SpeechAccessHandle unrelated = service.issueHandle(
                SpeechActorRef.player(UUID.randomUUID()), ORGANIZATION_SCOPE, NOW);
        SpeechAccessHandle operator = service.issueOperatorHandle(
                SpeechActorRef.player(UUID.randomUUID()), GlobalAuthorizationScope.INSTANCE, NOW);

        assertTrue(service.canCancel(submitterHandle, submitter, ORGANIZATION_SCOPE, NOW));
        assertTrue(service.canCancel(managerHandle, submitter, ORGANIZATION_SCOPE, NOW));
        assertFalse(service.canCancel(unrelated, submitter, ORGANIZATION_SCOPE, NOW));
        assertTrue(service.canCancel(operator, submitter, ORGANIZATION_SCOPE, NOW));
    }

    @Test
    void publicWorldObjectsAreOpenToPlayersByDefault() {
        UUID playerId = UUID.randomUUID();
        WorldObjectAuthorizationScope scope = new WorldObjectAuthorizationScope(
                WorldObjectOwner.publicOwnership(), new WorldObjectId(UUID.randomUUID()));
        PermissionsAuthorizationService service = service(emptyState());
        SpeechAccessHandle handle = service.issueHandle(
                SpeechActorRef.player(playerId), scope, NOW);

        assertTrue(service.check(handle,
                SpeechPermission.WORLD_OBJECT_CONFIGURE, NOW).allowed());
        assertTrue(service.check(handle,
                SpeechPermission.WORLD_OBJECT_BREAK, NOW).allowed());
    }

    @Test
    void publicWorldObjectsCanBeRestrictedToOperators() throws IOException {
        Path config = temporary.resolve("serverconfig")
                .resolve(WorldOwnershipConfig.FILE_NAME);
        Files.createDirectories(config.getParent());
        Files.writeString(config, """
                [ownership]
                public_requires_op = true
                default_placement_owner = "PERSONAL"
                """);
        WorldOwnershipConfig.load(temporary);

        SpeechActorRef player = SpeechActorRef.player(UUID.randomUUID());
        WorldObjectAuthorizationScope scope = new WorldObjectAuthorizationScope(
                WorldObjectOwner.publicOwnership(), new WorldObjectId(UUID.randomUUID()));
        PermissionsAuthorizationService service = service(emptyState());
        SpeechAccessHandle ordinary = service.issueHandle(player, scope, NOW);
        SpeechAccessHandle operator = service.issueOperatorHandle(player, scope, NOW);

        assertFalse(service.check(ordinary,
                SpeechPermission.WORLD_OBJECT_CONFIGURE, NOW).allowed());
        assertTrue(service.check(operator,
                SpeechPermission.WORLD_OBJECT_CONFIGURE, NOW).allowed());
    }

    private static PermissionsAuthorizationService service(ManagementStateSnapshot state) {
        return service(new AtomicReference<>(state));
    }

    private static PermissionsAuthorizationService service(
            AtomicReference<ManagementStateSnapshot> state) {
        return new PermissionsAuthorizationService(state::get, Duration.ofSeconds(30));
    }

    private static ManagementStateSnapshot emptyState() {
        return ManagementStateSnapshot.empty();
    }

    private static Organization organization(OrganizationStatus status) {
        return new Organization(ORGANIZATION_ID, "Metro A", status);
    }

    private static ManagementStateSnapshot snapshot(
            List<Organization> organizations,
            List<OrganizationMembership> memberships,
            List<AuthorizationGrant> grants
    ) {
        return new ManagementStateSnapshot(ManagementStateSnapshot.CURRENT_SCHEMA_VERSION, 1, NOW,
                new ManagementStateContent(organizations, memberships, grants, List.of(),
                        SpeechCatalogSnapshot.empty(), PronunciationDictionarySnapshot.empty()), List.of());
    }
}
