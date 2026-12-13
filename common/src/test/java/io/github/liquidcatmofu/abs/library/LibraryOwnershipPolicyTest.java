package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.library.LibraryOwnershipPolicy.*;
import io.github.liquidcatmofu.authorization.api.Membership;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LibraryOwnershipPolicyTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final UUID proposer = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();
    private final Instant now = Instant.EPOCH;
    private final Instant expiry = now.plusSeconds(60);
    private final OrganizationId old = new OrganizationId("old");
    private final OrganizationId next = new OrganizationId("next");
    private final LibraryFolder folder = new LibraryFolder("music", "Music", "parent", owner, "Owner", old, 23, 5);

    private OrganizationDirectory.Snapshot directory(OrganizationStatus status, boolean member) {
        var delegate = new Membership(old, proposer, Set.of("VIEWER"));
        return new OrganizationDirectory.Snapshot(List.of(new Organization(old, "Old", OrganizationStatus.ACTIVE),
                new Organization(next, "Next", status)), member
                ? List.of(delegate, new Membership(next, owner, Set.of("VIEWER"))) : List.of(delegate));
    }

    private final OrganizationDirectory.Snapshot active = directory(OrganizationStatus.ACTIVE, true);
    private final Current current = new Current(folder, proposer, false, active, now);
    private final Current direct = new Current(folder, owner, false, active, now);

    @Test void bilateralConsentIsExplicitEvenForOwnerAndOp() {
        for (Current context : List.of(current, direct, new Current(folder, proposer, true, active, now))) {
            var request = context.propose(id, new Transfer(target), expiry);
            assertTrue(request.approvals().isEmpty());
            assertThrows(LibraryAccess.Denied.class, () -> context.approve(request, proposer));
            var one = context.approve(request, target);
            assertThrows(LibraryAccess.Conflict.class, () -> context.approve(one, target));
            assertThrows(LibraryAccess.Denied.class, () -> context.candidate(one, "Next"));
            var both = context.approve(one, owner);
            assertEquals(id, both.id());
            assertEquals(new LibraryFolder("music", "Music", "parent", target, "Next", old, 23, 5),
                    context.candidate(both, "Next"));
        }
        assertThrows(IllegalArgumentException.class, () -> direct.propose(id, new Transfer(owner), expiry));
    }

    @Test void approvalAndFinalDecisionRejectChangedIdentityRevisionAndDeadline() {
        var one = current.approve(current.propose(id, new Transfer(target), expiry), owner);
        var both = current.approve(one, target);
        for (Current stale : List.of(new Current(folder, proposer, false, active, expiry),
                new Current(folder.nextRevision(), proposer, false, active, now),
                new Current(new LibraryFolder("other", "Music", "parent", owner, "Owner", old, 23, 5),
                        proposer, false, active, now),
                new Current(current.candidate(both, "Next"), proposer, false, active, now))) {
            assertThrows(LibraryAccess.Conflict.class, () -> stale.approve(one, target));
            assertThrows(LibraryAccess.Conflict.class, () -> stale.candidate(both, "Next"));
        }
    }

    @Test void initiatorCannotBorrowSignersPrivilegesOrKeepLostConfigure() {
        var request = current.propose(id, new Transfer(target), expiry);
        var both = current.approve(current.approve(request, owner), target);
        var departed = new OrganizationDirectory.Snapshot(active.organizations(), List.of());
        var revoked = new Current(folder, proposer, false, departed, now);
        assertThrows(LibraryAccess.Denied.class, () -> revoked.propose(id, new Transfer(target), expiry));
        for (Current context : List.of(revoked, direct, new Current(folder, proposer, false, null, now))) {
            assertThrows(LibraryAccess.Denied.class, () -> context.approve(request, owner));
            assertThrows(LibraryAccess.Denied.class, () -> context.candidate(both, "Next"));
        }
    }

    @Test void associationRequiresOwnerConsentAndCurrentActiveMembership() {
        var request = current.propose(id, new Association(next), expiry);
        assertThrows(LibraryAccess.Denied.class, () -> current.candidate(request, null));
        assertThrows(LibraryAccess.Denied.class, () -> current.approve(request, proposer));
        var approved = current.approve(request, owner);
        var expected = new LibraryFolder("music", "Music", "parent", owner, "Owner", next, 16, 5);
        assertEquals(expected, current.candidate(approved, null));
        assertEquals(expected, direct.candidate(direct.propose(id, new Association(next), expiry), null));
        for (var snapshot : List.of(directory(OrganizationStatus.ARCHIVED, true),
                directory(OrganizationStatus.TOMBSTONED, true), directory(OrganizationStatus.ACTIVE, false))) {
            var changed = new Current(folder, proposer, false, snapshot, now);
            assertThrows(LibraryAccess.Denied.class, () -> changed.approve(request, owner));
            assertThrows(LibraryAccess.Denied.class, () -> changed.candidate(approved, null));
        }
    }

    @Test void unlinkNeedsConsentButNoMembershipAndPreservesOthers() {
        var request = current.propose(id, new Association(null), expiry);
        assertThrows(LibraryAccess.Denied.class, () -> current.candidate(request, null));
        var expected = new LibraryFolder("music", "Music", "parent", owner, "Owner", null, 16, 5);
        assertEquals(expected, current.candidate(current.approve(request, owner), null));
        var unavailable = new Current(folder, owner, false, null, now);
        assertEquals(expected, unavailable.candidate(unavailable.propose(id, new Association(null), expiry), null));
        assertThrows(LibraryAccess.Conflict.class, () -> direct.propose(id, new Association(old), expiry));
        assertThrows(LibraryAccess.Denied.class, () -> unavailable.propose(id, new Association(next), expiry));
    }
}
