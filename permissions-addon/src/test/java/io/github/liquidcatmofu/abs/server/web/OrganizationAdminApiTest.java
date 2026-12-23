package io.github.liquidcatmofu.abs.server.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.liquidcatmofu.abs.authorization.AuthorizationGrant;
import io.github.liquidcatmofu.abs.authorization.AuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.ManagementStateContent;
import io.github.liquidcatmofu.abs.authorization.ManagementStateStore;
import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationArchiveConfirmations;
import io.github.liquidcatmofu.abs.authorization.OrganizationAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationManagement;
import io.github.liquidcatmofu.abs.authorization.OrganizationMembership;
import io.github.liquidcatmofu.abs.authorization.OrganizationRole;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.SpeechResourceAuthorization;
import io.github.liquidcatmofu.abs.authorization.WorldObjectAccessPolicy;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.library.ABSLibrary;
import io.github.liquidcatmofu.abs.library.FolderAccess;
import io.github.liquidcatmofu.abs.library.LibraryFolder;
import io.github.liquidcatmofu.abs.permissions.PermissionsAuthorizationService;
import io.github.liquidcatmofu.abs.permissions.PermissionsTestSupport;
import io.github.liquidcatmofu.abs.server.SpeechAudioAssetStore;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionary;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechCatalog;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrganizationAdminApiTest {
    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");
    private static final OrganizationId ORG_A = new OrganizationId("company_a");
    private static final OrganizationId ORG_B = new OrganizationId("company_b");
    private static final OrganizationId ORG_ARCH = new OrganizationId("company_arch");
    private static final OrganizationId ORG_TOMB = new OrganizationId("company_tomb");
    private static final UUID OP = UUID.fromString("00000000-0000-0000-0000-000000000601");
    private static final UUID OP2 = UUID.fromString("00000000-0000-0000-0000-000000000602");
    private static final UUID MANAGER_A = UUID.fromString("00000000-0000-0000-0000-000000000603");
    private static final UUID VIEWER_A = UUID.fromString("00000000-0000-0000-0000-000000000604");
    private static final UUID EDITOR_B = UUID.fromString("00000000-0000-0000-0000-000000000605");
    private static final UUID TARGET = UUID.fromString("00000000-0000-0000-0000-000000000606");
    private static final UUID OFFLINE = UUID.fromString("00000000-0000-0000-0000-000000000607");
    private static final UUID MEMBER_OBJECT = UUID.fromString("00000000-0000-0000-0000-000000000608");
    private static final SpeechActorRef SYSTEM = new SpeechActorRef(
            SpeechActorType.SYSTEM, "abs", "organization-api-test");

    @TempDir
    Path world;

    private final MutableClock clock = new MutableClock(NOW);
    private final Set<UUID> operators = new HashSet<>(Set.of(OP, OP2));
    private final Set<UUID> online = new HashSet<>(Set.of(OP, OP2, MANAGER_A, VIEWER_A,
            EDITOR_B, TARGET, MEMBER_OBJECT));
    private final Map<UUID, UUID> sessions = new java.util.HashMap<>();
    private OrganizationAdminApiHandler handler;
    private OrganizationArchiveConfirmations confirmations;

    @BeforeEach
    void setUp() throws Exception {
        WebSessionStore.clear();
        for (UUID player : List.of(OP, OP2, MANAGER_A, VIEWER_A, EDITOR_B, TARGET,
                OFFLINE, MEMBER_OBJECT)) {
            sessions.put(player, WebSessionStore.createSession(player));
        }
        ManagementStateStore store = ManagementStateStore.open(world, clock);
        store.transact(SYSTEM, GlobalAuthorizationScope.INSTANCE,
                "test.seed", "test", Map.of(), content -> new ManagementStateContent(
                        List.of(new Organization(ORG_A, "Company A", OrganizationStatus.ACTIVE),
                                new Organization(ORG_B, "Company B", OrganizationStatus.ACTIVE),
                                new Organization(ORG_ARCH, "Archived Company", OrganizationStatus.ARCHIVED),
                                new Organization(ORG_TOMB, "Tombstoned Company", OrganizationStatus.TOMBSTONED)),
                        List.of(new OrganizationMembership(ORG_A, MANAGER_A, Set.of(OrganizationRole.MANAGER)),
                                new OrganizationMembership(ORG_A, VIEWER_A, Set.of(OrganizationRole.VIEWER)),
                                new OrganizationMembership(ORG_A, MEMBER_OBJECT, Set.of(OrganizationRole.MANAGER)),
                                new OrganizationMembership(ORG_B, EDITOR_B, Set.of(OrganizationRole.EDITOR))),
                        List.of(), List.of(), SpeechCatalogSnapshot.empty(),
                        PronunciationDictionarySnapshot.empty()));
        ManagementState.resetForTests(clock);
        SpeechCatalog.init(world);
        PronunciationDictionary.init(world);
        SpeechAudioAssetStore.init(world);
        ABSLibrary.init(world);
        PermissionsTestSupport.installDetailed();
        confirmations = new OrganizationArchiveConfirmations();
        handler = new OrganizationAdminApiHandler(
                player -> Optional.of(operators.contains(player)),
                player -> online.contains(player) ? Optional.of(player) : Optional.empty(),
                clock,
                SpeechAuthorizationServiceRegistry.management().organizations(),
                ManagementState::snapshot,
                confirmations);
    }

    @AfterEach
    void tearDown() {
        WebSessionStore.clear();
        PermissionsTestSupport.clearRegistry();
    }

    @Test
    void operatorCreatesOrganizationWithoutAutoMembershipAndAuditIsRecorded() throws Exception {
        assertEquals(401, execute(null, "GET", "/api/organizations", "", false).getResponseCode());

        MemoryHttpExchange create = execute(OP, "POST", "/api/organizations",
                "{\"id\":\"neworg\",\"displayName\":\"New Organization\"}", true);
        assertEquals(201, create.getResponseCode(), response(create));
        JsonObject created = json(create);
        assertEquals("neworg", created.get("id").getAsString());
        assertEquals("ACTIVE", created.get("status").getAsString());
        assertTrue(ManagementState.snapshot().content().organizations().stream()
                .anyMatch(org -> org.id().value().equals("neworg")
                        && org.displayName().equals("New Organization")));
        assertTrue(ManagementState.snapshot().content().memberships().stream()
                .noneMatch(membership -> membership.organizationId().value().equals("neworg")));
        assertTrue(ManagementState.snapshot().auditEvents().stream()
                .anyMatch(event -> event.action().equals("organization.created")
                        && event.actor().equals(SpeechActorRef.player(OP))
                        && event.targetId().equals("neworg")));

        int auditBefore = ManagementState.snapshot().auditEvents().size();
        long revisionBefore = ManagementState.snapshot().revision();
        assertEquals(400, execute(OP, "POST", "/api/organizations",
                "{\"id\":\"company_a\",\"displayName\":\"Duplicate\"}", true).getResponseCode());
        assertEquals(400, execute(OP, "POST", "/api/organizations",
                "{\"id\":\"company_tomb\",\"displayName\":\"Reuse tombstone\"}", true).getResponseCode());
        assertEquals(400, execute(OP, "POST", "/api/organizations",
                "{\"id\":\"Bad ID\",\"displayName\":\"Invalid id\"}", true).getResponseCode());
        assertEquals(403, execute(MANAGER_A, "POST", "/api/organizations",
                "{\"id\":\"deniedorg\",\"displayName\":\"Denied\"}", true).getResponseCode());
        assertEquals(403, execute(OP, "POST", "/api/organizations",
                "{\"id\":\"nocsrf\",\"displayName\":\"No CSRF\"}", false).getResponseCode());
        assertEquals(400, execute(OP, "POST", "/api/organizations",
                "{\"id\":\"spoof\",\"displayName\":\"Spoof\",\"operator\":true}", true).getResponseCode());
        assertEquals(revisionBefore, ManagementState.snapshot().revision());
        assertEquals(auditBefore, ManagementState.snapshot().auditEvents().size());
    }

    @Test
    void listDetailMembersAndRolesExposeOnlyVisibleServerComputedAuthority() throws Exception {
        MemoryHttpExchange managerList = execute(MANAGER_A, "GET", "/api/organizations", "", false);
        assertEquals(200, managerList.getResponseCode());
        String managerBody = response(managerList);
        assertFalse(managerBody.contains("revision"));
        assertFalse(managerBody.contains("company_b"));
        assertFalse(managerBody.contains("company_arch"));
        assertFalse(managerBody.contains("company_tomb"));
        JsonObject managerOrg = organization(json(managerList), "company_a");
        assertEquals("Company A", managerOrg.get("displayName").getAsString());
        assertEquals("ACTIVE", managerOrg.get("status").getAsString());
        assertEquals(List.of("MANAGER"), strings(managerOrg.getAsJsonArray("roles")));
        assertTrue(managerOrg.get("canManageMembers").getAsBoolean());
        assertTrue(managerOrg.get("canSetMembers").getAsBoolean());
        assertTrue(managerOrg.get("canRemoveMembers").getAsBoolean());
        assertFalse(managerOrg.get("canArchive").getAsBoolean());
        assertFalse(json(managerList).get("canCreate").getAsBoolean());

        MemoryHttpExchange viewerList = execute(VIEWER_A, "GET", "/api/organizations", "", false);
        assertEquals(200, viewerList.getResponseCode());
        JsonObject viewerOrg = organization(json(viewerList), "company_a");
        assertEquals(List.of("VIEWER"), strings(viewerOrg.getAsJsonArray("roles")));
        assertFalse(viewerOrg.get("canManageMembers").getAsBoolean());
        assertFalse(viewerOrg.get("canSetMembers").getAsBoolean());
        assertFalse(viewerOrg.get("canArchive").getAsBoolean());

        MemoryHttpExchange viewerMembers = execute(VIEWER_A, "GET",
                "/api/organizations/company_a/members", "", false);
        assertEquals(403, viewerMembers.getResponseCode());
        MemoryHttpExchange managerMembers = execute(MANAGER_A, "GET",
                "/api/organizations/company_a/members", "", false);
        assertEquals(200, managerMembers.getResponseCode());
        String membersBody = response(managerMembers);
        assertFalse(membersBody.contains("revision"));
        JsonArray members = json(managerMembers).getAsJsonArray("members");
        assertEquals(3, members.size());
        assertTrue(members.toString().contains(VIEWER_A.toString()));

        assertEquals(404, execute(MANAGER_A, "GET",
                "/api/organizations/company_b", "", false).getResponseCode());
        assertEquals(404, execute(MANAGER_A, "GET",
                "/api/organizations/company_b/members", "", false).getResponseCode());
        assertEquals(404, execute(MANAGER_A, "GET",
                "/api/organizations/unknown", "", false).getResponseCode());

        MemoryHttpExchange opList = execute(OP, "GET", "/api/organizations", "", false);
        assertEquals(200, opList.getResponseCode());
        JsonObject opData = json(opList);
        assertTrue(opData.get("canCreate").getAsBoolean());
        assertEquals(4, opData.getAsJsonArray("organizations").size());
        assertTrue(opData.toString().contains("company_tomb"));
        JsonObject archived = organization(opData, "company_arch");
        assertTrue(archived.get("canManageMembers").getAsBoolean());
        assertFalse(archived.get("canSetMembers").getAsBoolean());
        assertFalse(archived.get("canRemoveMembers").getAsBoolean());
        assertFalse(archived.get("canArchive").getAsBoolean());

        MemoryHttpExchange roles = execute(VIEWER_A, "GET", "/api/organizations/roles", "", false);
        assertEquals(200, roles.getResponseCode());
        JsonArray roleList = json(roles).getAsJsonArray("roles");
        assertEquals(OrganizationRole.values().length, roleList.size());
        JsonObject managerRole = null;
        for (var element : roleList) {
            JsonObject role = element.getAsJsonObject();
            if (role.get("role").getAsString().equals("MANAGER")) managerRole = role;
        }
        assertNotNull(managerRole);
        assertTrue(strings(managerRole.getAsJsonArray("permissions")).contains("MEMBERSHIP_MANAGE"));
        assertTrue(strings(managerRole.getAsJsonArray("permissions")).contains("WORLD_OBJECT_TRANSFER"));
        assertFalse(strings(managerRole.getAsJsonArray("permissions")).contains("ORGANIZATION_MANAGE"));
    }

    @Test
    void managerPreservesMultipleRolesRejectsStaleOverwriteAndRequiresOnlineTarget() throws Exception {
        MemoryHttpExchange add = execute(MANAGER_A, "PUT",
                "/api/organizations/company_a/members/" + TARGET,
                "{\"roles\":[\"EDITOR\",\"REVIEWER\"],\"expectedRoles\":[]}", true);
        assertEquals(200, add.getResponseCode(), response(add));
        assertEquals(Set.of(OrganizationRole.EDITOR, OrganizationRole.REVIEWER), rolesOf(ORG_A, TARGET));

        MemoryHttpExchange update = execute(MANAGER_A, "PUT",
                "/api/organizations/company_a/members/" + TARGET,
                "{\"roles\":[\"REVIEWER\"],\"expectedRoles\":[\"EDITOR\",\"REVIEWER\"]}", true);
        assertEquals(200, update.getResponseCode(), response(update));
        assertEquals(Set.of(OrganizationRole.REVIEWER), rolesOf(ORG_A, TARGET));

        long revisionBefore = ManagementState.snapshot().revision();
        int auditBefore = ManagementState.snapshot().auditEvents().size();
        MemoryHttpExchange stale = execute(MANAGER_A, "PUT",
                "/api/organizations/company_a/members/" + TARGET,
                "{\"roles\":[\"VIEWER\"],\"expectedRoles\":[\"EDITOR\",\"REVIEWER\"]}", true);
        assertEquals(409, stale.getResponseCode());
        assertEquals(Set.of(OrganizationRole.REVIEWER), rolesOf(ORG_A, TARGET));
        assertEquals(revisionBefore, ManagementState.snapshot().revision());
        assertEquals(auditBefore, ManagementState.snapshot().auditEvents().size());

        // A concurrent change makes the old screen's removal stale as well.
        MemoryHttpExchange concurrent = execute(MANAGER_A, "PUT",
                "/api/organizations/company_a/members/" + TARGET,
                "{\"roles\":[\"EDITOR\"],\"expectedRoles\":[\"REVIEWER\"]}", true);
        assertEquals(200, concurrent.getResponseCode());
        assertEquals(409, execute(MANAGER_A, "DELETE",
                "/api/organizations/company_a/members/" + TARGET,
                "{\"expectedRoles\":[\"REVIEWER\"],\"reason\":\"stale\"}", true).getResponseCode());
        assertTrue(rolesOf(ORG_A, TARGET).contains(OrganizationRole.EDITOR));

        assertEquals(400, execute(MANAGER_A, "PUT",
                "/api/organizations/company_a/members/" + OFFLINE,
                "{\"roles\":[\"VIEWER\"],\"expectedRoles\":[]}", true).getResponseCode());
        assertFalse(ManagementState.snapshot().content().memberships().stream()
                .anyMatch(membership -> membership.playerId().equals(OFFLINE)));

        MemoryHttpExchange remove = execute(MANAGER_A, "DELETE",
                "/api/organizations/company_a/members/" + TARGET,
                "{\"expectedRoles\":[\"EDITOR\"],\"reason\":\"left company\"}", true);
        assertEquals(200, remove.getResponseCode(), response(remove));
        assertTrue(ManagementState.snapshot().content().memberships().stream()
                .noneMatch(membership -> membership.organizationId().equals(ORG_A)
                        && membership.playerId().equals(TARGET)));
        assertTrue(ManagementState.snapshot().auditEvents().stream()
                .anyMatch(event -> event.action().equals("organization.membership.removed")
                        && event.targetId().equals(TARGET.toString())
                        && "left company".equals(event.details().get("reason"))));
        // Empty role sets are rejected instead of deleting the member through set.
        assertEquals(400, execute(MANAGER_A, "PUT",
                "/api/organizations/company_a/members/" + VIEWER_A,
                "{\"roles\":[],\"expectedRoles\":[\"VIEWER\"]}", true).getResponseCode());
        assertTrue(rolesOf(ORG_A, VIEWER_A).contains(OrganizationRole.VIEWER));
    }

    @Test
    void memberMutationsRequireExpectedRolesAndRejectInvalidShapes() throws Exception {
        long revisionBefore = ManagementState.snapshot().revision();
        int auditBefore = ManagementState.snapshot().auditEvents().size();
        String path = "/api/organizations/company_a/members/" + TARGET;
        assertEquals(400, execute(MANAGER_A, "PUT", path,
                "{\"roles\":[\"VIEWER\"]}", true).getResponseCode());
        assertEquals(400, execute(MANAGER_A, "PUT", path,
                "{\"roles\":[\"VIEWER\"],\"expectedRoles\":\"VIEWER\"}", true).getResponseCode());
        assertEquals(400, execute(MANAGER_A, "PUT", path,
                "{\"roles\":[\"VIEWER\"],\"expectedRoles\":[\"UNKNOWN\"]}", true).getResponseCode());
        assertEquals(400, execute(MANAGER_A, "PUT", path,
                "{\"roles\":[\"VIEWER\"],\"expectedRoles\":[1]}", true).getResponseCode());
        assertEquals(400, execute(MANAGER_A, "PUT", path,
                "{\"roles\":[\"VIEWER\"],\"expectedRoles\":null}", true).getResponseCode());
        assertEquals(400, execute(MANAGER_A, "DELETE", path,
                "{\"reason\":\"missing expectedRoles\"}", true).getResponseCode());
        assertEquals(400, execute(MANAGER_A, "DELETE", path,
                "{\"expectedRoles\":\"VIEWER\"}", true).getResponseCode());
        assertEquals(400, execute(MANAGER_A, "DELETE", path,
                "{\"expectedRoles\":[\"UNKNOWN\"]}", true).getResponseCode());
        assertEquals(400, execute(MANAGER_A, "DELETE", path, "", true).getResponseCode());
        assertEquals(Set.of(), rolesOf(ORG_A, TARGET));
        assertEquals(revisionBefore, ManagementState.snapshot().revision());
        assertEquals(auditBefore, ManagementState.snapshot().auditEvents().size());
    }

    @Test
    void staleRequestsAfterAnotherAdminRemovedMemberReturnConflictWithoutStateChange() throws Exception {
        String path = "/api/organizations/company_a/members/" + TARGET;
        assertEquals(200, execute(OP, "PUT", path,
                "{\"roles\":[\"VIEWER\"],\"expectedRoles\":[]}", true).getResponseCode());
        assertEquals(200, execute(OP, "DELETE", path,
                "{\"expectedRoles\":[\"VIEWER\"],\"reason\":\"removed by another admin\"}", true).getResponseCode());
        assertTrue(rolesOf(ORG_A, TARGET).isEmpty());
        long revisionBefore = ManagementState.snapshot().revision();
        int auditBefore = ManagementState.snapshot().auditEvents().size();
        assertEquals(409, execute(MANAGER_A, "PUT", path,
                "{\"roles\":[\"EDITOR\"],\"expectedRoles\":[\"VIEWER\"]}", true).getResponseCode());
        assertEquals(409, execute(MANAGER_A, "DELETE", path,
                "{\"expectedRoles\":[\"VIEWER\"],\"reason\":\"stale removal\"}", true).getResponseCode());
        assertTrue(rolesOf(ORG_A, TARGET).isEmpty());
        assertEquals(revisionBefore, ManagementState.snapshot().revision());
        assertEquals(auditBefore, ManagementState.snapshot().auditEvents().size());
    }

    @Test
    void archivedOrganizationRejectsMemberRemovalThroughWebApiWithoutMutation() throws Exception {
        assertEquals(201, execute(OP, "POST", "/api/organizations",
                "{\"id\":\"archmembers\",\"displayName\":\"Archived Members\"}", true).getResponseCode());
        String path = "/api/organizations/archmembers/members/" + TARGET;
        assertEquals(200, execute(OP, "PUT", path,
                "{\"roles\":[\"VIEWER\"],\"expectedRoles\":[]}", true).getResponseCode());
        JsonObject pending = json(execute(OP, "POST",
                "/api/organizations/archmembers/archive/request",
                "{\"reason\":\"close before removal\"}", true));
        assertEquals(200, execute(OP, "POST",
                "/api/organizations/archmembers/archive/confirm",
                "{\"token\":\"" + pending.get("token").getAsString() + "\"}", true).getResponseCode());
        assertEquals(OrganizationStatus.ARCHIVED, statusOf(new OrganizationId("archmembers")));
        long revisionBefore = ManagementState.snapshot().revision();
        int auditBefore = ManagementState.snapshot().auditEvents().size();
        assertEquals(409, execute(OP, "DELETE", path,
                "{\"expectedRoles\":[\"VIEWER\"],\"reason\":\"archived removal\"}", true).getResponseCode());
        assertEquals(Set.of(OrganizationRole.VIEWER), rolesOf(new OrganizationId("archmembers"), TARGET));
        assertEquals(revisionBefore, ManagementState.snapshot().revision());
        assertEquals(auditBefore, ManagementState.snapshot().auditEvents().size());
    }

    @Test
    void crossOrganizationDirectAccessIsDeniedWithoutLeakingOrChangingState() throws Exception {
        long revisionBefore = ManagementState.snapshot().revision();
        int auditBefore = ManagementState.snapshot().auditEvents().size();
        assertEquals(404, execute(EDITOR_B, "GET",
                "/api/organizations/company_a", "", false).getResponseCode());
        assertEquals(404, execute(EDITOR_B, "GET",
                "/api/organizations/company_a/members", "", false).getResponseCode());
        assertEquals(404, execute(EDITOR_B, "PUT",
                "/api/organizations/company_a/members/" + TARGET,
                "{\"roles\":[\"VIEWER\"],\"expectedRoles\":[]}", true).getResponseCode());
        assertEquals(404, execute(EDITOR_B, "DELETE",
                "/api/organizations/company_a/members/" + VIEWER_A,
                "{\"expectedRoles\":[\"VIEWER\"]}", true).getResponseCode());
        assertEquals(403, execute(EDITOR_B, "POST",
                "/api/organizations/company_a/archive/request",
                "{\"reason\":\"not mine\"}", true).getResponseCode());
        assertEquals(403, execute(EDITOR_B, "POST",
                "/api/organizations/company_a/archive/confirm",
                "{\"token\":\"" + UUID.randomUUID() + "\"}", true).getResponseCode());
        assertEquals(revisionBefore, ManagementState.snapshot().revision());
        assertEquals(auditBefore, ManagementState.snapshot().auditEvents().size());
    }

    @Test
    void archiveRequiresTwoStepConfirmationWithReasonActorBindingExpiryAndLatestOperator() throws Exception {
        MemoryHttpExchange denied = execute(MANAGER_A, "POST",
                "/api/organizations/company_a/archive/request", "{\"reason\":\"shutdown\"}", true);
        assertEquals(403, denied.getResponseCode());
        assertEquals(400, execute(OP, "POST",
                "/api/organizations/company_a/archive/request", "{\"reason\":\"  \"}", true).getResponseCode());

        long revisionBefore = ManagementState.snapshot().revision();
        int auditBefore = ManagementState.snapshot().auditEvents().size();
        MemoryHttpExchange request = execute(OP, "POST",
                "/api/organizations/company_a/archive/request", "{\"reason\":\"company closed\"}", true);
        assertEquals(200, request.getResponseCode(), response(request));
        JsonObject pending = json(request);
        String token = pending.get("token").getAsString();
        assertEquals(NOW.plusSeconds(60).toString(), pending.get("expiresAt").getAsString());
        assertEquals(OrganizationStatus.ACTIVE, statusOf(ORG_A));
        assertEquals(revisionBefore, ManagementState.snapshot().revision());
        assertEquals(auditBefore, ManagementState.snapshot().auditEvents().size());

        // Another OP cannot confirm a token issued to OP.
        MemoryHttpExchange otherActor = execute(OP2, "POST",
                "/api/organizations/company_a/archive/confirm", "{\"token\":\"" + token + "\"}", true);
        assertEquals(403, otherActor.getResponseCode());
        assertEquals(OrganizationStatus.ACTIVE, statusOf(ORG_A));

        MemoryHttpExchange confirm = execute(OP, "POST",
                "/api/organizations/company_a/archive/confirm", "{\"token\":\"" + token + "\"}", true);
        assertEquals(200, confirm.getResponseCode(), response(confirm));
        assertEquals("ARCHIVED", json(confirm).get("status").getAsString());
        assertEquals(OrganizationStatus.ARCHIVED, statusOf(ORG_A));
        assertTrue(ManagementState.snapshot().auditEvents().stream()
                .anyMatch(event -> event.action().equals("organization.archived")
                        && event.details().get("reason").equals("company closed")));

        // Single-use and archived transition rejection.
        assertEquals(403, execute(OP, "POST",
                "/api/organizations/company_a/archive/confirm", "{\"token\":\"" + token + "\"}", true).getResponseCode());
        assertEquals(409, execute(OP, "POST",
                "/api/organizations/company_a/archive/request", "{\"reason\":\"again\"}", true).getResponseCode());

        // Expiry is checked at the exact 60-second boundary and does not mutate state.
        assertEquals(201, execute(OP, "POST", "/api/organizations",
                "{\"id\":\"expiringorg\",\"displayName\":\"Expiring\"}", true).getResponseCode());
        JsonObject expiringPending = json(execute(OP, "POST",
                "/api/organizations/expiringorg/archive/request", "{\"reason\":\"expires\"}", true));
        String expiringToken = expiringPending.get("token").getAsString();
        clock.advance(Duration.ofSeconds(60));
        long beforeExpiredConfirm = ManagementState.snapshot().revision();
        assertEquals(409, execute(OP, "POST",
                "/api/organizations/expiringorg/archive/confirm",
                "{\"token\":\"" + expiringToken + "\"}", true).getResponseCode());
        assertEquals(OrganizationStatus.ACTIVE, statusOf(new OrganizationId("expiringorg")));
        assertEquals(beforeExpiredConfirm, ManagementState.snapshot().revision());

        // Losing OP authority before confirmation rejects without mutation.
        JsonObject lossPending = json(execute(OP, "POST",
                "/api/organizations/expiringorg/archive/request", "{\"reason\":\"lost op\"}", true));
        String lossToken = lossPending.get("token").getAsString();
        operators.remove(OP);
        long beforeLossConfirm = ManagementState.snapshot().revision();
        assertEquals(403, execute(OP, "POST",
                "/api/organizations/expiringorg/archive/confirm",
                "{\"token\":\"" + lossToken + "\"}", true).getResponseCode());
        assertEquals(OrganizationStatus.ACTIVE, statusOf(new OrganizationId("expiringorg")));
        assertEquals(beforeLossConfirm, ManagementState.snapshot().revision());
        operators.add(OP);
    }

    @Test
    void removingMembershipRevokesStaticLibraryDynamicSpeechAndWorldObjectAuthority() throws Exception {
        LibraryFolder folder = new LibraryFolder("music", "Company Music", null,
                UUID.randomUUID(), "Owner", ORG_A, 7, 0);
        WorldObjectIdentity object = WorldObjectIdentity.placed(
                WorldObjectOwner.organization(ORG_A));
        SpeechActorRef member = SpeechActorRef.player(MEMBER_OBJECT);
        SpeechAuthorizationService authorization = new PermissionsAuthorizationService();
        ManagementStateContent before = ManagementState.snapshot().content();
        OrganizationDirectory.Snapshot directoryBefore = directory(before);
        assertTrue(FolderAccess.evaluate(folder, MEMBER_OBJECT, false, directoryBefore).allows(
                FolderAccess.Permission.READ));
        assertTrue(SpeechResourceAuthorization.decision(before, member, false,
                new OrganizationAuthorizationScope(ORG_A), SpeechPermission.SPEECH_VIEW, clock.instant()).allowed());
        assertTrue(WorldObjectAccessPolicy.check(authorization, member, false, object,
                SpeechPermission.WORLD_OBJECT_CONFIGURE, clock.instant()).allowed());

        assertEquals(200, execute(OP, "DELETE",
                "/api/organizations/company_a/members/" + MEMBER_OBJECT,
                "{\"expectedRoles\":[\"MANAGER\"]}", true).getResponseCode());

        ManagementStateContent after = ManagementState.snapshot().content();
        OrganizationDirectory.Snapshot directoryAfter = directory(after);
        assertFalse(FolderAccess.evaluate(folder, MEMBER_OBJECT, false, directoryAfter).allows(
                FolderAccess.Permission.READ));
        assertFalse(SpeechResourceAuthorization.decision(after, member, false,
                new OrganizationAuthorizationScope(ORG_A), SpeechPermission.SPEECH_VIEW, clock.instant()).allowed());
        assertFalse(WorldObjectAccessPolicy.check(authorization, member, false, object,
                SpeechPermission.WORLD_OBJECT_CONFIGURE, clock.instant()).allowed());
    }

    @Test
    void webAndOrganizationServiceShareTheSameAtomicState() throws Exception {
        MemoryHttpExchange created = execute(OP, "POST", "/api/organizations",
                "{\"id\":\"sharedorg\",\"displayName\":\"Shared\"}", true);
        assertEquals(201, created.getResponseCode());
        OrganizationManagement service = SpeechAuthorizationServiceRegistry.management().organizations();
        assertNotNull(service.listMemberships(SpeechActorRef.player(OP), true,
                new OrganizationId("sharedorg"), clock.instant()));

        service.setMembership(SpeechActorRef.player(OP), true,
                new OrganizationId("sharedorg"), TARGET,
                Set.of(OrganizationRole.EDITOR, OrganizationRole.OPERATOR), clock.instant());
        MemoryHttpExchange members = execute(OP, "GET",
                "/api/organizations/sharedorg/members", "", false);
        assertEquals(200, members.getResponseCode());
        assertTrue(response(members).contains(TARGET.toString()));
        assertTrue(response(members).contains("EDITOR"));
        assertTrue(response(members).contains("OPERATOR"));
    }

    private OrganizationDirectory.Snapshot directory(ManagementStateContent content) {
        return new OrganizationDirectory.Snapshot(content.organizations(),
                content.memberships().stream().map(membership ->
                        new io.github.liquidcatmofu.authorization.api.Membership(
                                membership.organizationId(), membership.playerId(),
                                membership.roles().stream().map(Enum::name)
                                        .collect(java.util.stream.Collectors.toUnmodifiableSet())))
                        .toList());
    }

    private OrganizationStatus statusOf(OrganizationId id) {
        return ManagementState.snapshot().content().organizations().stream()
                .filter(org -> org.id().equals(id)).findFirst().orElseThrow().status();
    }

    private Set<OrganizationRole> rolesOf(OrganizationId orgId, UUID playerId) {
        return ManagementState.snapshot().content().memberships().stream()
                .filter(membership -> membership.organizationId().equals(orgId)
                        && membership.playerId().equals(playerId))
                .map(OrganizationMembership::roles).findFirst().orElse(Set.of());
    }

    private MemoryHttpExchange execute(UUID player, String method, String path,
                                       String body, boolean csrf) {
        MemoryHttpExchange exchange = new MemoryHttpExchange(method, URI.create(path),
                body.getBytes(StandardCharsets.UTF_8));
        if (player != null) {
            exchange.getRequestHeaders().set("Cookie",
                    WebAuthHelper.sessionCookieHeader(sessions.get(player)));
        }
        if (csrf) exchange.getRequestHeaders().set(WebAuthHelper.CSRF_HEADER, "1");
        exchange.getRequestHeaders().set("Content-Type", "application/json");
        try {
            handler.handle(exchange);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return exchange;
    }

    private static String response(MemoryHttpExchange exchange) {
        return new String(exchange.responseBytes(), StandardCharsets.UTF_8);
    }

    private static JsonObject json(MemoryHttpExchange exchange) {
        return JsonParser.parseString(response(exchange)).getAsJsonObject();
    }

    private static JsonObject organization(JsonObject response, String id) {
        for (var element : response.getAsJsonArray("organizations")) {
            JsonObject organization = element.getAsJsonObject();
            if (organization.get("id").getAsString().equals(id)) return organization;
        }
        throw new AssertionError("missing organization " + id);
    }

    private static List<String> strings(JsonArray array) {
        return java.util.stream.StreamSupport.stream(array.spliterator(), false)
                .map(element -> element.getAsString()).toList();
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }
}
