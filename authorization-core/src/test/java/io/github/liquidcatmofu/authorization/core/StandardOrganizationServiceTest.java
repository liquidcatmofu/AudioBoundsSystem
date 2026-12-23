package io.github.liquidcatmofu.authorization.core;

import io.github.liquidcatmofu.authorization.api.*;
import io.github.liquidcatmofu.abs.authorization.*;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.time.*;
import java.util.*;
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
    private StandardOrganizationService service(Store store) {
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
