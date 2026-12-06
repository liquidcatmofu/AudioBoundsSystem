package io.github.liquidcatmofu.authorization.api;

import io.github.liquidcatmofu.abs.authorization.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AuthorizationContractsTest {
    @Test
    void grantExpiryIsExclusiveAndCreationIsInclusive() {
        Instant now = Instant.parse("2026-12-07T00:00:00Z");
        Grant grant = new Grant(UUID.randomUUID(), SpeechActorRef.anonymous("test"),
                new ScopeKey("test:scope", Map.of(), Optional.empty()),
                Set.of(new PermissionId("test", "use")), now, Optional.of(now.plusSeconds(1)));
        assertFalse(grant.isActiveAt(now.minusNanos(1)));
        assertTrue(grant.isActiveAt(now));
        assertFalse(grant.isActiveAt(now.plusSeconds(1)));
    }

    @Test
    void scopeIdentityAndMembershipRolesAreImmutable() {
        Map<String,String> identity = new HashMap<>(Map.of("id", "one"));
        ScopeKey first = new ScopeKey("test:scope", identity, Optional.empty());
        identity.put("id", "two");
        assertEquals("one", first.identity().get("id"));
        assertNotEquals(first, new ScopeKey("test:other", first.identity(), Optional.empty()));
        assertThrows(UnsupportedOperationException.class, () -> first.identity().clear());
        Set<String> roles = new HashSet<>(Set.of("viewer"));
        Membership membership = new Membership(new OrganizationId("metro_a"), UUID.randomUUID(), roles);
        roles.add("manager");
        assertEquals(Set.of("viewer"), membership.roles());
    }

    @Test
    void permissionsAreNamespacedAndRejectMalformedIdentifiers() {
        assertNotEquals(new PermissionId("abs", "speech.view"), new PermissionId("other", "speech.view"));
        assertThrows(IllegalArgumentException.class, () -> new PermissionId("ABS", "view"));
        assertThrows(IllegalArgumentException.class, () -> new PermissionId("abs", "../view"));
    }
}
