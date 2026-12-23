package io.github.liquidcatmofu.authorization.core;

import io.github.liquidcatmofu.authorization.api.*;
import io.github.liquidcatmofu.abs.authorization.*;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import static org.junit.jupiter.api.Assertions.*;

class StandardOrganizationServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final OrganizationId ORG = new OrganizationId("metro_a");
    private static final PermissionId MANAGE = new PermissionId("test", "membership.manage");
    private final SpeechActorRef op = SpeechActorRef.player(UUID.randomUUID());
    private ScopeKey scope(OrganizationId id) { return new ScopeKey("test:org", Map.of(), Optional.of(id)); }
    private static final class Store implements AuthorizationStateStore {
        AuthorizationState state = new AuthorizationState(0, List.of(), List.of(), List.of());
        final List<AuditContext> audit = new ArrayList<>();
        public AuthorizationState snapshot() { return state; }
        public AuthorizationState transact(AuditContext context, UnaryOperator<AuthorizationContent> mutation) {
            AuthorizationContent proposed = mutation.apply(state.content());
            state = new AuthorizationState(state.revision() + 1, proposed);
            audit.add(context);
            return state;
        }
    }
    private StandardOrganizationService service(AuthorizationStateStore store) {
        StandardAuthorizationService authorization = new StandardAuthorizationService(store::snapshot,
                Map.of("manager", Set.of(MANAGE)), Set.of(MANAGE), new AuthorizationPolicy() {
                    public boolean supports(ScopeKey scope) { return true; }
                    public boolean allowedWhenArchived(PermissionId permission) { return false; }
                    public SpeechAuthorizationDecision resourceDecision(SpeechActorRef actor, ScopeKey scope, PermissionId permission) { return null; }
                }, Duration.ofSeconds(30));
        return new StandardOrganizationService(authorization, store, MANAGE,
                new ScopeKey("test:global", Map.of(), Optional.empty()), this::scope,
                (actor, operator, scope, permission, now) -> authorization.evaluate(store.snapshot(), actor, operator, scope, permission, now));
    }

    @Test void createsMembershipsAndArchivesWithoutMinecraftOrPersistenceImplementation() throws IOException {
        Store store = new Store();
        StandardOrganizationService service = service(store);
        service.create(op, true, ORG, "Metro A");
        UUID manager = UUID.randomUUID();
        service.setMembership(op, true, ORG, manager, Set.of("manager"), NOW);
        assertEquals(1, service.listMemberships(SpeechActorRef.player(manager), false, ORG, NOW).size());
        service.archive(op, true, ORG, "closed");
        AuthorizationState before = store.snapshot();
        assertThrows(IllegalStateException.class, () -> service.setMembership(op, true, ORG, UUID.randomUUID(), Set.of("manager"), NOW));
        assertThrows(IllegalArgumentException.class, () -> service.create(op, true, ORG, "Reused"));
        assertSame(before, store.snapshot());
        assertEquals(3, store.audit.size());
        assertEquals(3, before.revision());
    }

    @Test void refusesTombstoneReuseAndUnauthorizedMutationWithoutAuditOrRevision() throws IOException {
        Store store = new Store();
        store.state = new AuthorizationState(4, List.of(new Organization(ORG, "Old company", OrganizationStatus.TOMBSTONED)), List.of(), List.of());
        StandardOrganizationService service = service(store);
        assertThrows(IllegalArgumentException.class, () -> service.create(op, true, ORG, "New company"));
        assertThrows(SecurityException.class, () -> service.create(op, false, new OrganizationId("metro_b"), "B"));
        assertEquals(4, store.snapshot().revision());
        assertTrue(store.audit.isEmpty());
    }

    @Test
    void removesMembershipWhenExpectedRolesMatchesLatestState() throws IOException {
        Store store = new Store();
        StandardOrganizationService service = service(store);
        service.create(op, true, ORG, "Metro A");
        UUID manager = UUID.randomUUID();
        service.setMembership(op, true, ORG, manager, Set.of("manager"), NOW);
        AuthorizationState before = store.snapshot();
        assertThrows(OrganizationManagementConflict.class, () ->
                service.removeMembership(op, true, ORG, manager, NOW, "stale",
                        Set.of("manager", "editor")));
        assertSame(before, store.snapshot());
        service.removeMembership(op, true, ORG, manager, NOW, "left", Set.of("manager"));
        assertTrue(service.listMemberships(op, true, ORG, NOW).isEmpty());
    }

    @Test
    void rejectsMembershipRemovalWhenOrganizationArchivedInTransaction() throws IOException {
        Store store = new Store();
        StandardOrganizationService service = service(store);
        service.create(op, true, ORG, "Metro A");
        UUID manager = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        service.setMembership(op, true, ORG, manager, Set.of("manager"), NOW);
        service.setMembership(op, true, ORG, target, Set.of("manager"), NOW);
        AtomicReference<AuthorizationState> archived = new AtomicReference<>();
        AuthorizationStateStore racingStore = new AuthorizationStateStore() {
            @Override public AuthorizationState snapshot() { return store.snapshot(); }
            @Override
            public AuthorizationState transact(AuditContext context, UnaryOperator<AuthorizationContent> mutation) {
                try {
                    service.archive(op, true, ORG, "closed during removal");
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
                archived.set(store.snapshot());
                return store.transact(context, mutation);
            }
        };
        StandardOrganizationService racing = service(racingStore);
        assertThrows(OrganizationManagementConflict.class, () ->
                racing.removeMembership(op, true, ORG, target, NOW, "remove", Set.of("manager")));
        assertSame(archived.get(), store.snapshot());
        assertTrue(store.snapshot().content().memberships().stream()
                .anyMatch(membership -> membership.playerId().equals(target)));
        assertEquals(OrganizationStatus.ARCHIVED,
                store.snapshot().content().organizations().get(0).status());
        assertEquals(4, store.audit.size());
    }

    @Test
    void listMembershipsAuthorizesAndReadsFromOneSnapshot() {
        UUID manager = UUID.randomUUID();
        UUID visibleMember = UUID.randomUUID();
        UUID privateMember = UUID.randomUUID();
        AuthorizationState before = new AuthorizationState(7,
                List.of(new Organization(ORG, "Metro A", OrganizationStatus.ACTIVE)),
                List.of(new Membership(ORG, manager, Set.of("manager")),
                        new Membership(ORG, visibleMember, Set.of("viewer"))),
                List.of());
        AuthorizationState after = new AuthorizationState(8,
                List.of(new Organization(ORG, "Metro A", OrganizationStatus.ACTIVE)),
                List.of(new Membership(ORG, privateMember, Set.of("manager"))),
                List.of());
        int[] authorizedCalls = {0};
        AuthorizationStateStore sequence = new AuthorizationStateStore() {
            AuthorizationState state = before;
            @Override public AuthorizationState snapshot() {
                authorizedCalls[0]++;
                AuthorizationState result = state;
                if (authorizedCalls[0] == 1) state = after;
                return result;
            }
            @Override public AuthorizationState transact(AuditContext context,
                                                        UnaryOperator<AuthorizationContent> mutation) {
                throw new UnsupportedOperationException();
            }
        };
        StandardAuthorizationService authorization = new StandardAuthorizationService(sequence::snapshot,
                Map.of("manager", Set.of(MANAGE)), Set.of(MANAGE), new AuthorizationPolicy() {
                    public boolean supports(ScopeKey scope) { return true; }
                    public boolean allowedWhenArchived(PermissionId permission) { return false; }
                    public SpeechAuthorizationDecision resourceDecision(SpeechActorRef actor,
                            ScopeKey scope, PermissionId permission) { return null; }
                }, Duration.ofSeconds(30));
        StandardOrganizationService service = new StandardOrganizationService(authorization, sequence, MANAGE,
                new ScopeKey("test:global", Map.of(), Optional.empty()), this::scope,
                (actor, operator, scope, permission, now) -> {
                    throw new AssertionError("membership list must not use a separate snapshot check");
                });

        List<Membership> members = service.listMemberships(
                SpeechActorRef.player(manager), false, ORG, NOW);
        assertEquals(1, authorizedCalls[0]);
        assertEquals(Set.of(manager, visibleMember),
                members.stream().map(Membership::playerId).collect(java.util.stream.Collectors.toSet()));
        assertTrue(members.stream().noneMatch(membership -> membership.playerId().equals(privateMember)));

        AuthorizationStateStore deniedSequence = new AuthorizationStateStore() {
            @Override public AuthorizationState snapshot() { return after; }
            @Override public AuthorizationState transact(AuditContext context,
                                                        UnaryOperator<AuthorizationContent> mutation) {
                throw new UnsupportedOperationException();
            }
        };
        StandardOrganizationService denied = new StandardOrganizationService(authorization, deniedSequence,
                MANAGE, new ScopeKey("test:global", Map.of(), Optional.empty()), this::scope,
                (actor, operator, scope, permission, now) -> {
                    throw new AssertionError("membership list must not use a separate snapshot check");
                });
        assertThrows(SecurityException.class, () -> denied.listMemberships(
                SpeechActorRef.player(manager), false, ORG, NOW));
    }

    @Test void staleRoleSetExpectationIsRejectedInsideTransactionWithoutAuditOrRevision() throws IOException {
        Store store = new Store();
        StandardOrganizationService service = service(store);
        service.create(op, true, ORG, "Metro A");
        UUID manager = UUID.randomUUID();
        service.setMembership(op, true, ORG, manager, Set.of("manager", "editor"), NOW);
        AuthorizationState before = store.snapshot();
        int auditBefore = store.audit.size();

        assertThrows(OrganizationManagementConflict.class, () ->
                service.setMembership(op, true, ORG, manager, Set.of("viewer"),
                        Set.of("manager"), NOW));
        assertSame(before, store.snapshot());
        assertEquals(auditBefore, store.audit.size());
        assertEquals(Set.of("manager", "editor"), service.listMemberships(
                op, true, ORG, NOW).stream().filter(m -> m.playerId().equals(manager))
                .findFirst().orElseThrow().roles());

        service.setMembership(op, true, ORG, manager, Set.of("viewer"),
                Set.of("manager", "editor"), NOW);
        AuthorizationState afterSet = store.snapshot();
        int auditAfterSet = store.audit.size();
        assertThrows(OrganizationManagementConflict.class, () ->
                service.removeMembership(op, true, ORG, manager, NOW, "stale",
                        Set.of("manager", "editor")));
        assertSame(afterSet, store.snapshot());
        assertEquals(auditAfterSet, store.audit.size());
        assertEquals(Set.of("viewer"), service.listMemberships(
                op, true, ORG, NOW).stream().filter(m -> m.playerId().equals(manager))
                .findFirst().orElseThrow().roles());
    }
}
