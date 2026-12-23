package io.github.liquidcatmofu.abs.authorization;
import io.github.liquidcatmofu.abs.permissions.PermissionsAuthorizationService;

import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import io.github.liquidcatmofu.abs.speech.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** The frozen legacy evaluator is test-only. The approved check/commit race fix is tested separately. */
class AuthorizationCompatibilityTest {
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final OrganizationId A = new OrganizationId("metro_a");
    private static final OrganizationId B = new OrganizationId("metro_b");
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    @TempDir Path directory;
    @AfterEach void reset() { WorldOwnershipConfig.reset(); }

    @Test
    void exactDecisionsMatchAcrossActorsRolesScopesLifecycleAndPublicModes() throws Exception {
        List<SpeechActorRef> actors = new ArrayList<>();
        for (SpeechActorType type : SpeechActorType.values()) actors.add(new SpeechActorRef(type, "unknown-provider", PLAYER.toString()));
        actors.add(new SpeechActorRef(SpeechActorType.PLAYER, "test", "not-a-uuid"));
        List<Set<OrganizationRole>> roles = new ArrayList<>();
        roles.add(Set.of());
        for (OrganizationRole role : OrganizationRole.values()) roles.add(Set.of(role));
        roles.add(Set.of(OrganizationRole.EDITOR, OrganizationRole.REVIEWER));
        List<OrganizationStatus> statuses = new ArrayList<>(Arrays.asList(OrganizationStatus.values()));
        statuses.add(null);
        int comparisons = 0;
        for (boolean opOnly : List.of(false, true)) {
            Path config = directory.resolve("serverconfig/" + WorldOwnershipConfig.FILE_NAME);
            Files.createDirectories(config.getParent());
            Files.writeString(config, "[ownership]\npublic_requires_op = " + opOnly + "\ndefault_placement_owner = \"PERSONAL\"\n");
            WorldOwnershipConfig.load(directory);
            for (OrganizationStatus status : statuses) for (Set<OrganizationRole> roleSet : roles) for (SpeechActorRef actor : actors) {
                List<Organization> organizations = new ArrayList<>(List.of(new Organization(B, "B", OrganizationStatus.ACTIVE)));
                if (status != null) organizations.add(new Organization(A, "A", status));
                List<OrganizationMembership> memberships = new ArrayList<>(List.of(new OrganizationMembership(B, PLAYER, Set.of(OrganizationRole.MANAGER))));
                if (status != null && !roleSet.isEmpty()) memberships.add(new OrganizationMembership(A, PLAYER, roleSet));
                ManagementStateSnapshot state = snapshot(organizations, memberships, List.of());
                SpeechAuthorizationService old = new LegacySpeechAuthorizationService(() -> state, Duration.ofSeconds(30));
                SpeechAuthorizationService current = new PermissionsAuthorizationService(() -> state, Duration.ofSeconds(30));
                for (AuthorizationScope scope : scopes()) for (boolean operator : List.of(false, true)) {
                    Object before = issue(old, actor, scope, operator);
                    Object after = issue(current, actor, scope, operator);
                    if (before instanceof String) { assertEquals(before, after); continue; }
                    assertInstanceOf(SpeechAccessHandle.class, after);
                    for (SpeechPermission permission : SpeechPermission.values()) {
                        assertEquals(old.check((SpeechAccessHandle) before, permission, NOW),
                                current.check((SpeechAccessHandle) after, permission, NOW),
                                () -> actor + " / " + scope + " / " + roleSet + " / " + status + " / " + operator + " / " + permission);
                        comparisons++;
                    }
                    assertEquals(old.check((SpeechAccessHandle) before, null, NOW), current.check((SpeechAccessHandle) after, null, NOW));
                    for (Instant time : List.of(NOW.plusSeconds(29), NOW.plusSeconds(30))) {
                        assertEquals(old.check((SpeechAccessHandle) before, SpeechPermission.SPEECH_VIEW, time),
                                current.check((SpeechAccessHandle) after, SpeechPermission.SPEECH_VIEW, time));
                    }
                }
            }
        }
        assertTrue(comparisons > 50000, "The compatibility matrix must exercise the full policy surface");
    }

    @Test
    void grantsRevocationAndCancellationRemainCompatible() {
        AuthorizationScope scope = new SpeechAuthorizationScope(SpeechScope.organization(A));
        SpeechActorRef actor = new SpeechActorRef(SpeechActorType.INTEGRATION, "test", "announcer");
        AuthorizationGrant grant = new AuthorizationGrant(UUID.randomUUID(), actor, scope,
                Set.of(SpeechPermission.SPEECH_SYNTHESIZE, SpeechPermission.PREPARATION_JOB_MANAGE), NOW,
                Optional.of(NOW.plusSeconds(10)));
        AtomicReference<ManagementStateSnapshot> state = new AtomicReference<>(snapshot(
                List.of(new Organization(A, "A", OrganizationStatus.ACTIVE)), List.of(), List.of(grant)));
        SpeechAuthorizationService old = new LegacySpeechAuthorizationService(state::get, Duration.ofSeconds(30));
        SpeechAuthorizationService current = new PermissionsAuthorizationService(state::get, Duration.ofSeconds(30));
        SpeechAccessHandle before = old.issueHandle(actor, scope, NOW);
        SpeechAccessHandle after = current.issueHandle(actor, scope, NOW);
        for (Instant time : List.of(NOW.minusNanos(1), NOW, NOW.plusSeconds(9), NOW.plusSeconds(10), NOW.plusSeconds(30))) {
            for (SpeechPermission permission : SpeechPermission.values()) assertEquals(old.check(before, permission, time), current.check(after, permission, time));
            assertEquals(old.canCancel(before, SpeechActorRef.anonymous("other"), scope, time), current.canCancel(after, SpeechActorRef.anonymous("other"), scope, time));
            assertEquals(old.canCancel(before, actor, GlobalAuthorizationScope.INSTANCE, time), current.canCancel(after, actor, GlobalAuthorizationScope.INSTANCE, time));
        }
        state.set(snapshot(state.get().content().organizations(), List.of(), List.of()));
        assertEquals(old.check(before, SpeechPermission.SPEECH_SYNTHESIZE, NOW), current.check(after, SpeechPermission.SPEECH_SYNTHESIZE, NOW));
        assertFalse(current.check(after, SpeechPermission.SPEECH_SYNTHESIZE, NOW).allowed());
    }

    private static Object issue(SpeechAuthorizationService service, SpeechActorRef actor, AuthorizationScope scope, boolean operator) {
        try { return operator ? service.issueOperatorHandle(actor, scope, NOW) : service.issueHandle(actor, scope, NOW); }
        catch (SecurityException rejected) { return rejected.getClass().getName() + ":" + rejected.getMessage(); }
    }
    private static List<AuthorizationScope> scopes() {
        WorldObjectId id = new WorldObjectId(PLAYER);
        return List.of(GlobalAuthorizationScope.INSTANCE, new OrganizationAuthorizationScope(A),
                new SpeechAuthorizationScope(SpeechScope.publicScope()), new SpeechAuthorizationScope(SpeechScope.organization(A)),
                new StaticAudioAuthorizationScope(StaticAudioOwnership.personal(PLAYER)),
                new StaticAudioAuthorizationScope(StaticAudioOwnership.organization(A)),
                new StaticAudioAuthorizationScope(StaticAudioOwnership.publicOwnership()),
                new WorldObjectAuthorizationScope(WorldObjectOwner.personal(PLAYER), id),
                new WorldObjectAuthorizationScope(WorldObjectOwner.organization(A), id),
                new WorldObjectAuthorizationScope(WorldObjectOwner.publicOwnership(), id));
    }
    private static ManagementStateSnapshot snapshot(List<Organization> organizations, List<OrganizationMembership> memberships, List<AuthorizationGrant> grants) {
        return new ManagementStateSnapshot(1, 4, NOW, new ManagementStateContent(organizations, memberships, grants,
                List.of(), SpeechCatalogSnapshot.empty(), PronunciationDictionarySnapshot.empty()), List.of());
    }
}
