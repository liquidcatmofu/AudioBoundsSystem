package io.github.liquidcatmofu.authorization.core;

import io.github.liquidcatmofu.authorization.api.*;
import io.github.liquidcatmofu.abs.authorization.*;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class StandardAuthorizationServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final OrganizationId A = new OrganizationId("metro_a");
    private static final OrganizationId B = new OrganizationId("metro_b");
    private static final PermissionId READ = new PermissionId("test", "read");
    private static final PermissionId WRITE = new PermissionId("test", "write");
    private static final PermissionId EXTRA = new PermissionId("other", "new_permission");
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final AtomicReference<AuthorizationState> state = new AtomicReference<>(new AuthorizationState(1,
            List.of(new Organization(A, "A", OrganizationStatus.ACTIVE), new Organization(B, "B", OrganizationStatus.ACTIVE)), List.of(), List.of()));
    private static ScopeKey scope(OrganizationId id) { return new ScopeKey("test:org", Map.of(), Optional.of(id)); }
    private StandardAuthorizationService service() {
        return new StandardAuthorizationService(state::get,
                Map.of("reader", Set.of(READ), "writer", Set.of(WRITE), "manager", Set.of(READ, WRITE)),
                Set.of(READ, WRITE, EXTRA), new AuthorizationPolicy() {
                    public boolean supports(ScopeKey scope) { return scope.type().equals("test:org") && scope.identity().isEmpty() && scope.organizationId().isPresent(); }
                    public boolean allowedWhenArchived(PermissionId permission) { return READ.equals(permission); }
                    public SpeechAuthorizationDecision resourceDecision(SpeechActorRef actor, ScopeKey scope, PermissionId permission) { return null; }
                }, Duration.ofSeconds(30));
    }

    @Test
    void rejectsForgedForeignExpiredAndPostRestartHandles() {
        StandardAuthorizationService first = service();
        AccessHandle handle = first.issueHandle(SpeechActorRef.player(PLAYER), scope(A), NOW);
        assertEquals("ACCESS_HANDLE_FOREIGN", service().check(handle, READ, NOW).code());
        assertEquals("ACCESS_HANDLE_EXPIRED", first.check(handle, READ, NOW.plusSeconds(30)).code());
        AccessHandle forged = new AccessHandle() {
            public SpeechActorRef actor() { throw new AssertionError("Do not trust foreign handle methods"); }
            public Instant expiresAt() { throw new AssertionError(); }
            public long grantRevision() { throw new AssertionError(); }
        };
        assertEquals("ACCESS_HANDLE_FOREIGN", first.check(forged, READ, NOW).code());
    }

    @Test
    void combinesRolesOnlyInTargetOrganizationAndDoesNotExpandManagers() {
        state.set(state.get().withMemberships(List.of(new Membership(A, PLAYER, Set.of("reader", "writer")),
                new Membership(B, PLAYER, Set.of("reader")))));
        StandardAuthorizationService service = service();
        AccessHandle a = service.issueHandle(SpeechActorRef.player(PLAYER), scope(A), NOW);
        AccessHandle b = service.issueHandle(SpeechActorRef.player(PLAYER), scope(B), NOW);
        assertTrue(service.check(a, READ, NOW).allowed());
        assertTrue(service.check(a, WRITE, NOW).allowed());
        assertFalse(service.check(b, WRITE, NOW).allowed());
        state.set(state.get().withMemberships(List.of(new Membership(A, PLAYER, Set.of("manager")))));
        assertFalse(service.check(a, EXTRA, NOW).allowed());
        state.set(state.get().withMemberships(List.of()));
        assertFalse(service.check(a, READ, NOW).allowed());
    }

    @Test
    void unknownPermissionsAndUnsupportedScopesFailClosedEvenForOperator() {
        StandardAuthorizationService service = service();
        AccessHandle op = service.issueAuthenticatedHandle(SpeechActorRef.player(PLAYER), scope(A), true, NOW);
        assertEquals("PERMISSION_UNKNOWN", service.check(op, new PermissionId("unknown", "read"), NOW).code());
        assertThrows(SecurityException.class, () -> service.issueHandle(SpeechActorRef.player(PLAYER),
                new ScopeKey("unregistered:scope", Map.of(), Optional.empty()), NOW));
        assertEquals("SCOPE_UNSUPPORTED", service.evaluate(state.get(), SpeechActorRef.player(PLAYER), true,
                new ScopeKey("test:org", Map.of("forged", "value"), Optional.of(A)), READ, NOW).code());
    }

    @Test
    void everyActorKindNeedsNarrowActiveGrantAndCannotReuseItInAnotherScope() {
        for (SpeechActorType type : SpeechActorType.values()) {
            SpeechActorRef actor = new SpeechActorRef(type, "test", "service");
            Grant grant = new Grant(UUID.randomUUID(), actor, scope(A), Set.of(READ), NOW, Optional.of(NOW.plusSeconds(10)));
            state.set(state.get().withGrants(List.of(grant)));
            StandardAuthorizationService service = service();
            AccessHandle handle = service.issueHandle(actor, scope(A), NOW);
            assertTrue(service.check(handle, READ, NOW).allowed());
            assertFalse(service.check(handle, WRITE, NOW).allowed());
            assertFalse(service.check(handle, READ, NOW.plusSeconds(10)).allowed());
            assertFalse(service.check(service.issueHandle(actor, scope(B), NOW), READ, NOW).allowed());
            state.set(state.get().withGrants(List.of()));
            assertFalse(service.check(handle, READ, NOW).allowed());
        }
    }

    @Test
    void rechecksArchiveAndTombstoneOnExistingHandle() {
        state.set(state.get().withMemberships(List.of(new Membership(A, PLAYER, Set.of("manager")))));
        StandardAuthorizationService service = service();
        AccessHandle handle = service.issueHandle(SpeechActorRef.player(PLAYER), scope(A), NOW);
        state.set(state.get().withOrganizations(List.of(new Organization(A, "A", OrganizationStatus.ARCHIVED))));
        assertTrue(service.check(handle, READ, NOW).allowed());
        assertEquals("ORGANIZATION_ARCHIVED", service.check(handle, WRITE, NOW).code());
        state.set(state.get().withOrganizations(List.of(new Organization(A, "A", OrganizationStatus.TOMBSTONED))));
        assertEquals("ORGANIZATION_TOMBSTONED", service.check(handle, READ, NOW).code());
        assertThrows(SecurityException.class, () -> service.issueHandle(SpeechActorRef.player(PLAYER), scope(A), NOW));
    }
}
