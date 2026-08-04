package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.speech.SpeechAssetKey;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKeyCanonicalizer;
import io.github.liquidcatmofu.abs.speech.VoiceProfileId;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrganizationAuthorizationContractsTest {
    private static final OrganizationId COMPANY_A = new OrganizationId("company_a");
    private static final OrganizationId COMPANY_B = new OrganizationId("company_b");

    @Test
    void organizationIdsAreStableMachineIdentifiers() {
        assertEquals("company_a", COMPANY_A.value());
        assertThrows(IllegalArgumentException.class, () -> new OrganizationId("CompanyA"));
        assertThrows(IllegalArgumentException.class, () -> new OrganizationId("a"));
        assertThrows(IllegalArgumentException.class, () -> new OrganizationId("company.a"));
    }

    @Test
    void scopeKindsRequireExactlyTheirApplicableOwnerIdentifier() {
        UUID playerId = UUID.randomUUID();

        assertEquals(playerId, WorldObjectOwner.personal(playerId).playerId().orElseThrow());
        assertEquals(COMPANY_A,
                StaticAudioOwnership.organization(COMPANY_A).organizationId().orElseThrow());
        assertTrue(WorldObjectOwner.publicOwnership().playerId().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new WorldObjectOwner(
                WorldObjectOwner.Kind.PUBLIC, Optional.of(playerId), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new SpeechScope(
                SpeechScope.Kind.ORGANIZATION, Optional.empty()));
    }

    @Test
    void rolesMapToPermissionsWithoutLeakingGlobalOrganizationManagement() {
        assertTrue(OrganizationRole.VIEWER.permits(SpeechPermission.SPEECH_RESOLVE_APPROVED));
        assertFalse(OrganizationRole.VIEWER.permits(SpeechPermission.CATALOG_REVIEW));
        assertTrue(OrganizationRole.REVIEWER.permits(SpeechPermission.CATALOG_REVIEW));
        assertFalse(OrganizationRole.REVIEWER.permits(SpeechPermission.PRONUNCIATION_EDIT));
        assertTrue(OrganizationRole.MANAGER.permits(SpeechPermission.MEMBERSHIP_MANAGE));
        assertFalse(OrganizationRole.MANAGER.permits(SpeechPermission.ORGANIZATION_MANAGE));
    }

    @Test
    void membershipCombinesAssignedRoles() {
        OrganizationMembership membership = new OrganizationMembership(
                COMPANY_A, UUID.randomUUID(), Set.of(OrganizationRole.EDITOR, OrganizationRole.BUILDER));

        assertTrue(membership.permits(SpeechPermission.PRONUNCIATION_EDIT));
        assertTrue(membership.permits(SpeechPermission.WORLD_OBJECT_PLACE));
        assertFalse(membership.permits(SpeechPermission.CATALOG_REVIEW));
    }

    @Test
    void scopedSemanticIdsSeparateIdenticalLocalIdsAcrossCompanies() {
        ScopedSemanticId companyAId = ScopedSemanticId.organization(COMPANY_A, "station:中央");
        ScopedSemanticId companyBId = ScopedSemanticId.organization(COMPANY_B, "station:中央");

        assertEquals("org.company_a:station:中央", companyAId.value());
        assertEquals(companyAId, ScopedSemanticId.parse(companyAId.value()));
        assertEquals("public:station:中央", ScopedSemanticId.publicId("station:中央").value());

        SpeechAssetKey companyAKey = key(companyAId);
        SpeechAssetKey companyBKey = key(companyBId);
        assertNotEquals(SpeechAssetKeyCanonicalizer.persistenceId(companyAKey),
                SpeechAssetKeyCanonicalizer.persistenceId(companyBKey));
    }

    @Test
    void semanticIdFactoriesNormalizeUnicodeAndRejectUnscopedInput() {
        assertEquals(ScopedSemanticId.publicId("café"), ScopedSemanticId.publicId("cafe\u0301"));
        assertThrows(IllegalArgumentException.class, () -> ScopedSemanticId.parse("station:中央"));
        assertThrows(IllegalArgumentException.class, () -> ScopedSemanticId.publicId("\0bad"));
    }

    @Test
    void grantsHaveValidatedTimeBounds() {
        Instant now = Instant.parse("2026-08-04T00:00:00Z");
        AuthorizationGrant grant = new AuthorizationGrant(
                UUID.randomUUID(), SpeechActorRef.player(UUID.randomUUID()),
                new SpeechAuthorizationScope(SpeechScope.organization(COMPANY_A)),
                Set.of(SpeechPermission.SPEECH_VIEW), now, Optional.of(now.plusSeconds(60)));

        assertTrue(grant.isActiveAt(now));
        assertFalse(grant.isActiveAt(now.plusSeconds(60)));
        assertThrows(IllegalArgumentException.class, () -> new AuthorizationGrant(
                UUID.randomUUID(), grant.actor(), grant.scope(), grant.permissions(), now, Optional.of(now)));
    }

    @Test
    void accessHandlesAreShortLivedAndDoNotExposeTheirToken() {
        Instant now = Instant.parse("2026-08-04T00:00:00Z");
        SpeechActorRef actor = SpeechActorRef.anonymous("cc_tweaked");
        SpeechAccessHandle handle = new SpeechAccessHandle(
                UUID.randomUUID(), UUID.randomUUID(), actor,
                new SpeechAuthorizationScope(SpeechScope.publicScope()), false,
                now.plusSeconds(30), 7);

        assertEquals(actor, handle.actor());
        assertEquals(7, handle.grantRevision());
        assertFalse(handle.isExpiredAt(now.plusSeconds(29)));
        assertTrue(handle.isExpiredAt(now.plusSeconds(30)));
        assertFalse(handle.toString().contains("token"));
        assertEquals(0, SpeechAccessHandle.class.getConstructors().length);
        assertFalse(java.io.Serializable.class.isAssignableFrom(SpeechAccessHandle.class));
    }

    private static SpeechAssetKey key(ScopedSemanticId semanticId) {
        return new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                semanticId.value(), 1, 1);
    }
}
