package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.authorization.api.Membership;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static io.github.liquidcatmofu.abs.library.FolderAccess.Kind.*;
import static io.github.liquidcatmofu.abs.library.FolderAccess.Permission.*;
import static io.github.liquidcatmofu.abs.library.FolderAccess.evaluate;
import static org.junit.jupiter.api.Assertions.*;

class ABSLibraryAccessTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final UUID guest = UUID.randomUUID();
    private final OrganizationId alpha = new OrganizationId("alpha");
    private final OrganizationId beta = new OrganizationId("beta");

    private LibraryFolder folder(int bits) {
        return new LibraryFolder("music", "Music", null, owner, "Owner", alpha, bits, 0);
    }

    private OrganizationDirectory.Snapshot snapshot(OrganizationStatus status, String role) {
        var organizations = List.of(new Organization(alpha, "Alpha", status),
                new Organization(beta, "Beta", OrganizationStatus.ACTIVE));
        var unrelated = new Membership(beta, member, Set.of("MANAGER"));
        return new OrganizationDirectory.Snapshot(organizations, role == null ? List.of(unrelated)
                : List.of(unrelated, new Membership(alpha, member, Set.of(role)),
                        new Membership(alpha, owner, Set.of("VIEWER"))));
    }

    @Test
    void allMasksSelectExactlyOneClassWithoutRoleExpansion() {
        var viewer = snapshot(OrganizationStatus.ACTIVE, "VIEWER");
        var manager = snapshot(OrganizationStatus.ACTIVE, "MANAGER");
        for (int bits = 0; bits < 64; bits++) {
            var resource = folder(bits);
            assertEquals(new FolderAccess(OP, 7), evaluate(resource, owner, true, viewer));
            assertEquals(new FolderAccess(OP, 7), evaluate(resource, guest, true, viewer));
            assertEquals(new FolderAccess(OWNER, 7), evaluate(resource, owner, false, viewer));
            var group = evaluate(resource, member, false, viewer);
            assertEquals(new FolderAccess(ORGANIZATION, bits & 7), group);
            assertEquals(group, evaluate(resource, member, false, manager));
            var others = evaluate(resource, guest, false, viewer);
            assertEquals(new FolderAccess(OTHERS, bits >>> 3), others);
            assertEquals((bits & 1) != 0, group.allows(READ));
            assertEquals((bits & 2) != 0, group.allows(WRITE));
            assertEquals((bits & 4) != 0, group.allows(CONFIGURE));
            assertEquals((bits & 6) == 6, group.allows(WRITE, CONFIGURE));
            assertEquals((bits & 8) != 0, others.allows(READ));
            assertEquals((bits & 16) != 0, others.allows(WRITE));
            assertEquals((bits & 32) != 0, others.allows(CONFIGURE));
            assertEquals((bits & 56) == 56, others.allows(READ, WRITE, CONFIGURE));
        }
    }

    @Test
    void departureReclassifiesOnlyNonOwnersAndMayIncreaseAccess() {
        var before = snapshot(OrganizationStatus.ACTIVE, "OPERATOR");
        var after = snapshot(OrganizationStatus.ACTIVE, null);
        assertFalse(evaluate(folder(56), member, false, before).allows(READ));
        assertTrue(evaluate(folder(56), member, false, after).allows(READ));
        assertFalse(evaluate(folder(7), member, false, after).allows(READ));
        assertEquals(OWNER, evaluate(folder(0), owner, false, after).kind());
        var personal = new LibraryFolder("music", "Music", null, owner, "Owner", null, 16, 0);
        assertEquals(new FolderAccess(OTHERS, 2), evaluate(personal, member, false, null));
    }

    @Test
    void unavailableOrganizationIsNeverOthersAndArchiveOnlyLimitsItsMembers() {
        var resource = folder(63);
        assertEquals(FolderAccess.DENIED, evaluate(resource, guest, false, null));
        assertEquals(FolderAccess.DENIED, evaluate(resource, member, false,
                new OrganizationDirectory.Snapshot(List.of(), List.of())));
        assertEquals(FolderAccess.DENIED, evaluate(resource, member, false,
                snapshot(OrganizationStatus.TOMBSTONED, null)));
        assertEquals(FolderAccess.DENIED, evaluate(resource, null, true, null));
        assertEquals(OP, evaluate(resource, guest, true, null).kind());
        assertEquals(OWNER, evaluate(resource, owner, false, null).kind());
        var archived = snapshot(OrganizationStatus.ARCHIVED, "MANAGER");
        assertEquals(new FolderAccess(ORGANIZATION, 1), evaluate(resource, member, false, archived));
        assertEquals(new FolderAccess(OTHERS, 7), evaluate(resource, guest, false, archived));
        assertFalse(evaluate(folder(56), member, false, archived).allows(READ));
    }
}
