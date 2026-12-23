package io.github.liquidcatmofu.abs.authorization;
import io.github.liquidcatmofu.abs.permissions.PermissionsAuthorizationService;

import io.github.liquidcatmofu.abs.permissions.PermissionsTestSupport;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldObjectIdentityTest {
    private static final Instant NOW = Instant.parse("2026-08-04T15:00:00Z");
    private static final OrganizationId ORGANIZATION_ID = new OrganizationId("metro_a");

    @BeforeEach
    void installDetailedRegistry() {
        PermissionsTestSupport.installDetailed();
    }

    @AfterEach
    void clearDetailedRegistry() {
        PermissionsTestSupport.clearRegistry();
    }

    @Test
    void placementCreatesAnImmutableObjectIdAndPersonalOwner() {
        UUID playerId = UUID.randomUUID();
        WorldObjectIdentity identity = WorldObjectIdentity.placedBy(playerId);

        assertEquals(playerId, identity.owner().playerId().orElseThrow());
        assertEquals(0, identity.ownershipRevision());
        assertNotEquals(WorldObjectIdentity.placedBy(playerId).objectId(), identity.objectId());
    }

    @Test
    void transferRequiresExpectedRevisionAndPreservesObjectId() {
        WorldObjectIdentity initial = WorldObjectIdentity.placedBy(UUID.randomUUID());
        WorldObjectIdentity transferred = initial.transfer(
                WorldObjectOwner.organization(ORGANIZATION_ID), 0);

        assertEquals(initial.objectId(), transferred.objectId());
        assertEquals(1, transferred.ownershipRevision());
        assertEquals(ORGANIZATION_ID, transferred.owner().organizationId().orElseThrow());
        assertThrows(IllegalStateException.class, () -> transferred.transfer(
                WorldObjectOwner.publicOwnership(), 0));
    }

    @Test
    void organizationRoleControlsWorldObjectOperations() {
        UUID playerId = UUID.randomUUID();
        WorldObjectIdentity identity = new WorldObjectIdentity(
                WorldObjectId.create(), WorldObjectOwner.organization(ORGANIZATION_ID), 0);
        ManagementStateSnapshot snapshot = state(playerId, OrganizationRole.BUILDER);
        PermissionsAuthorizationService authorization = new PermissionsAuthorizationService(
                () -> snapshot, Duration.ofSeconds(30));

        assertTrue(WorldObjectAccessPolicy.check(authorization, SpeechActorRef.player(playerId), false,
                identity, SpeechPermission.WORLD_OBJECT_CONFIGURE, NOW).allowed());
        assertFalse(WorldObjectAccessPolicy.check(authorization, SpeechActorRef.player(playerId), false,
                identity, SpeechPermission.WORLD_OBJECT_TRIGGER, NOW).allowed());
    }

    @Test
    void linkCompatibilityRejectsCrossOrganizationTargets() {
        WorldObjectOwner companyA = WorldObjectOwner.organization(ORGANIZATION_ID);
        WorldObjectOwner companyB = WorldObjectOwner.organization(new OrganizationId("metro_b"));

        assertTrue(WorldObjectAccessPolicy.linkOwnersCompatible(companyA, companyA));
        assertTrue(WorldObjectAccessPolicy.linkOwnersCompatible(companyA,
                WorldObjectOwner.publicOwnership()));
        assertFalse(WorldObjectAccessPolicy.linkOwnersCompatible(companyA, companyB));
        assertFalse(WorldObjectAccessPolicy.linkOwnersCompatible(
                WorldObjectOwner.personal(UUID.randomUUID()), companyA));
    }

    private static ManagementStateSnapshot state(UUID playerId, OrganizationRole role) {
        Organization organization = new Organization(
                ORGANIZATION_ID, "Metro A", OrganizationStatus.ACTIVE);
        OrganizationMembership membership = new OrganizationMembership(
                ORGANIZATION_ID, playerId, Set.of(role));
        ManagementStateContent content = new ManagementStateContent(
                List.of(organization), List.of(membership), List.of(), List.of(),
                SpeechCatalogSnapshot.empty(), PronunciationDictionarySnapshot.empty());
        return new ManagementStateSnapshot(
                ManagementStateSnapshot.CURRENT_SCHEMA_VERSION, 1, NOW, content, List.of());
    }
}
