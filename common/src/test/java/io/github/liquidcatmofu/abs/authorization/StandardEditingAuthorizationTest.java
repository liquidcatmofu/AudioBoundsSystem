package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import io.github.liquidcatmofu.abs.library.FolderAccess;
import io.github.liquidcatmofu.abs.library.LibraryFolder;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StandardEditingAuthorizationTest {
    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");
    private static final OrganizationId ORG = new OrganizationId("company_a");

    @TempDir
    Path world;

    @AfterEach
    void reset() {
        WorldOwnershipConfig.reset();
    }

    private void configureAllowEditOthers(boolean value) throws IOException {
        Path config = world.resolve("serverconfig").resolve(WorldOwnershipConfig.FILE_NAME);
        Files.createDirectories(config.getParent());
        Files.writeString(config, "[editing]\nallow_edit_others = " + value + "\n");
        WorldOwnershipConfig.load(world);
        assertEquals(value, WorldOwnershipConfig.allowEditOthers());
    }

    private ManagementStateSnapshot snapshot() {
        return snapshot(List.of());
    }

    private ManagementStateSnapshot snapshot(List<AuthorizationGrant> grants) {
        Organization organization = new Organization(ORG, "Company A", OrganizationStatus.ACTIVE);
        return new ManagementStateSnapshot(ManagementStateSnapshot.CURRENT_SCHEMA_VERSION, 1, NOW,
                new ManagementStateContent(List.of(organization), List.of(), grants, List.of(),
                        SpeechCatalogSnapshot.empty(), PronunciationDictionarySnapshot.empty()),
                List.of());
    }

    private static DefaultSpeechAuthorizationService service(ManagementStateSnapshot snapshot) {
        return new DefaultSpeechAuthorizationService(() -> snapshot, Duration.ofSeconds(30));
    }

    private static SpeechAuthorizationDecision check(DefaultSpeechAuthorizationService service,
                                                     SpeechActorRef actor, AuthorizationScope scope,
                                                     SpeechPermission permission) {
        SpeechAccessHandle handle = service.issueHandle(actor, scope, NOW);
        return service.check(handle, permission, NOW);
    }

    @Test
    void trueAllowsCollaborativeEditingOfPersonalOrganizationAndPublicObjects() throws Exception {
        configureAllowEditOthers(true);
        UUID owner = UUID.randomUUID();
        UUID collaborator = UUID.randomUUID();
        SpeechActorRef other = SpeechActorRef.player(collaborator);
        DefaultSpeechAuthorizationService service = service(snapshot());

        WorldObjectId personal = WorldObjectId.create();
        WorldObjectAuthorizationScope personalScope = new WorldObjectAuthorizationScope(
                WorldObjectOwner.personal(owner), personal);
        for (SpeechPermission permission : List.of(SpeechPermission.WORLD_OBJECT_VIEW,
                SpeechPermission.WORLD_OBJECT_TRIGGER, SpeechPermission.WORLD_OBJECT_CONFIGURE,
                SpeechPermission.WORLD_OBJECT_LINK, SpeechPermission.WORLD_OBJECT_BREAK)) {
            assertTrue(check(service, other, personalScope, permission).allowed(), permission.name());
        }
        assertFalse(check(service, other, personalScope, SpeechPermission.WORLD_OBJECT_TRANSFER).allowed());

        WorldObjectAuthorizationScope organizationScope = new WorldObjectAuthorizationScope(
                WorldObjectOwner.organization(ORG), WorldObjectId.create());
        assertTrue(check(service, other, organizationScope, SpeechPermission.WORLD_OBJECT_CONFIGURE).allowed());
        WorldObjectAuthorizationScope publicScope = new WorldObjectAuthorizationScope(
                WorldObjectOwner.publicOwnership(), WorldObjectId.create());
        assertTrue(check(service, other, publicScope, SpeechPermission.WORLD_OBJECT_CONFIGURE).allowed());

        SpeechAuthorizationScope publicSpeech = new SpeechAuthorizationScope(SpeechScope.publicScope());
        assertTrue(check(service, other, publicSpeech, SpeechPermission.SPEECH_VIEW).allowed());
        assertTrue(check(service, other, publicSpeech, SpeechPermission.SPEECH_RESOLVE_APPROVED).allowed());
        assertTrue(check(service, other, publicSpeech, SpeechPermission.SPEECH_SYNTHESIZE).allowed());
        assertFalse(check(service, other, publicSpeech, SpeechPermission.CATALOG_REVIEW).allowed());
        assertFalse(check(service, other, publicSpeech, SpeechPermission.PRONUNCIATION_REVIEW).allowed());

        // Linking is not blocked by personal ownership boundaries in standard mode.
        assertTrue(WorldObjectAccessPolicy.linkOwnersCompatible(
                WorldObjectOwner.personal(owner), WorldObjectOwner.personal(collaborator)));

        // Unknown-owner objects follow the same allow/deny switch.
        assertTrue(service.checkUnowned(other, false, SpeechPermission.WORLD_OBJECT_CONFIGURE, NOW).allowed());
        assertTrue(service.checkUnowned(other, false, SpeechPermission.WORLD_OBJECT_BREAK, NOW).allowed());
    }

    @Test
    void falseRestrictsEditingButKeepsViewingPlaybackAndOwnEditingAvailable() throws Exception {
        configureAllowEditOthers(false);
        UUID owner = UUID.randomUUID();
        UUID otherPlayer = UUID.randomUUID();
        SpeechActorRef ownerActor = SpeechActorRef.player(owner);
        SpeechActorRef other = SpeechActorRef.player(otherPlayer);
        DefaultSpeechAuthorizationService service = service(snapshot());

        WorldObjectAuthorizationScope personal = new WorldObjectAuthorizationScope(
                WorldObjectOwner.personal(owner), WorldObjectId.create());
        assertTrue(check(service, ownerActor, personal, SpeechPermission.WORLD_OBJECT_CONFIGURE).allowed());
        assertTrue(check(service, ownerActor, personal, SpeechPermission.WORLD_OBJECT_BREAK).allowed());
        assertTrue(check(service, other, personal, SpeechPermission.WORLD_OBJECT_VIEW).allowed());
        assertTrue(check(service, other, personal, SpeechPermission.WORLD_OBJECT_TRIGGER).allowed());
        assertFalse(check(service, other, personal, SpeechPermission.WORLD_OBJECT_CONFIGURE).allowed());
        assertFalse(check(service, other, personal, SpeechPermission.WORLD_OBJECT_BREAK).allowed());
        assertFalse(check(service, other, personal, SpeechPermission.WORLD_OBJECT_LINK).allowed());
        assertFalse(check(service, other, personal, SpeechPermission.WORLD_OBJECT_TRANSFER).allowed());

        WorldObjectAuthorizationScope organization = new WorldObjectAuthorizationScope(
                WorldObjectOwner.organization(ORG), WorldObjectId.create());
        assertFalse(check(service, other, organization, SpeechPermission.WORLD_OBJECT_CONFIGURE).allowed());
        assertTrue(check(service, other, organization, SpeechPermission.WORLD_OBJECT_VIEW).allowed());
        WorldObjectAuthorizationScope publicObject = new WorldObjectAuthorizationScope(
                WorldObjectOwner.publicOwnership(), WorldObjectId.create());
        assertFalse(check(service, other, publicObject, SpeechPermission.WORLD_OBJECT_CONFIGURE).allowed());
        assertTrue(check(service, other, publicObject, SpeechPermission.WORLD_OBJECT_TRIGGER).allowed());

        assertFalse(service.checkUnowned(other, false, SpeechPermission.WORLD_OBJECT_CONFIGURE, NOW).allowed());
        assertTrue(service.checkUnowned(other, false, SpeechPermission.WORLD_OBJECT_VIEW, NOW).allowed());

        SpeechAuthorizationScope publicSpeech = new SpeechAuthorizationScope(SpeechScope.publicScope());
        assertTrue(check(service, other, publicSpeech, SpeechPermission.SPEECH_VIEW).allowed());
        assertTrue(check(service, other, publicSpeech, SpeechPermission.SPEECH_RESOLVE_APPROVED).allowed());
        assertTrue(check(service, other, publicSpeech, SpeechPermission.SPEECH_SYNTHESIZE).allowed());

        // OP remains unrestricted in both modes.
        SpeechAccessHandle op = service.issueOperatorHandle(SpeechActorRef.player(otherPlayer), personal, NOW);
        assertTrue(service.check(op, SpeechPermission.WORLD_OBJECT_CONFIGURE, NOW).allowed());
        assertTrue(service.check(op, SpeechPermission.WORLD_OBJECT_TRANSFER, NOW).allowed());

        // Detailed-only scope permissions stay unavailable without the addon.
        assertFalse(check(service, other, new OrganizationAuthorizationScope(ORG),
                SpeechPermission.WORLD_OBJECT_PLACE).allowed());
        assertFalse(check(service, other, publicSpeech, SpeechPermission.CATALOG_REVIEW).allowed());
    }

    @Test
    void nonPlayerStoredGrantsRemainDisabledWhilePublicSpeechAndOperatorWork() throws Exception {
        configureAllowEditOthers(false);
        SpeechActorRef integration = new SpeechActorRef(SpeechActorType.INTEGRATION,
                "announcer", "external-subject");
        AuthorizationScope organizationSpeech = new SpeechAuthorizationScope(
                SpeechScope.organization(ORG));
        AuthorizationScope publicSpeech = new SpeechAuthorizationScope(SpeechScope.publicScope());
        List<AuthorizationGrant> grants = List.of(
                new AuthorizationGrant(UUID.randomUUID(), integration, organizationSpeech,
                        Set.of(SpeechPermission.SPEECH_VIEW, SpeechPermission.SPEECH_SYNTHESIZE,
                                SpeechPermission.PRONUNCIATION_EDIT),
                        NOW.minusSeconds(10), Optional.of(NOW.plusSeconds(60))),
                new AuthorizationGrant(UUID.randomUUID(), integration, publicSpeech,
                        Set.of(SpeechPermission.SPEECH_SYNTHESIZE),
                        NOW.minusSeconds(10), Optional.of(NOW.plusSeconds(60))));
        DefaultSpeechAuthorizationService service = service(snapshot(grants));

        // Persisted detailed grants are preserved in state but ignored by the standard policy.
        for (SpeechPermission permission : List.of(SpeechPermission.SPEECH_VIEW,
                SpeechPermission.SPEECH_SYNTHESIZE, SpeechPermission.PRONUNCIATION_EDIT)) {
            SpeechAuthorizationDecision denied = check(service, integration, organizationSpeech, permission);
            assertFalse(denied.allowed(), permission.name());
            assertEquals("PERMISSION_DENIED", denied.code());
        }
        assertFalse(check(service, integration, publicSpeech,
                SpeechPermission.SPEECH_SYNTHESIZE).allowed());
        assertTrue(check(service, integration, publicSpeech, SpeechPermission.SPEECH_VIEW).allowed());
        assertTrue(check(service, integration, publicSpeech,
                SpeechPermission.SPEECH_RESOLVE_APPROVED).allowed());

        SpeechAccessHandle operator = service.issueOperatorHandle(integration, organizationSpeech, NOW);
        assertTrue(service.check(operator, SpeechPermission.PRONUNCIATION_EDIT, NOW).allowed());
    }

    @Test
    void standardLibraryPolicyPreservesOwnerEditingAndPublicView() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        LibraryFolder folder = new LibraryFolder("music", "Music", null, owner, "Owner", null, 1, 0);

        configureAllowEditOthers(false);
        FolderAccess denied = StandardLibraryPolicy.INSTANCE.evaluate(folder, other, false, null);
        assertTrue(denied.allows(FolderAccess.Permission.READ));
        assertFalse(denied.allows(FolderAccess.Permission.WRITE));
        assertFalse(denied.allows(FolderAccess.Permission.CONFIGURE));
        assertTrue(StandardLibraryPolicy.INSTANCE.evaluate(folder, owner, false, null)
                .allows(FolderAccess.Permission.READ, FolderAccess.Permission.WRITE,
                        FolderAccess.Permission.CONFIGURE));

        configureAllowEditOthers(true);
        FolderAccess collaborative = StandardLibraryPolicy.INSTANCE.evaluate(folder, other, false, null);
        assertTrue(collaborative.allows(FolderAccess.Permission.READ, FolderAccess.Permission.WRITE,
                FolderAccess.Permission.CONFIGURE));
        assertTrue(StandardLibraryPolicy.INSTANCE.execution(folder,
                        WorldObjectOwner.personal(owner), null).allows(FolderAccess.Permission.READ));
    }
}
