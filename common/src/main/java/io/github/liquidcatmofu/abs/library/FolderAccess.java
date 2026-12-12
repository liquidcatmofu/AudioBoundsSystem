package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.util.UUID;

/** ADR-034. One effective class, never a union of roles or grants. */
public record FolderAccess(Kind kind, int permissions) {
    public enum Kind { OP, OWNER, ORGANIZATION, OTHERS, DENIED }
    public enum Permission {
        READ(1), WRITE(2), CONFIGURE(4);

        private final int mask;
        Permission(int mask) { this.mask = mask; }
    }

    private static final int ALL = 7;
    public static final FolderAccess DENIED = new FolderAccess(Kind.DENIED, 0);

    public FolderAccess {
        if (kind == null || (permissions & ~ALL) != 0 || (kind == Kind.DENIED && permissions != 0)) {
            throw new IllegalArgumentException("Invalid folder decision");
        }
    }

    public boolean allows(Permission required, Permission... additional) {
        int mask = required.mask;
        for (Permission permission : additional) mask |= permission.mask;
        return (permissions & mask) == mask;
    }

    /** The host authenticates the player and OP flag. A missing snapshot is not non-membership. */
    public static FolderAccess evaluate(LibraryFolder folder, UUID player, boolean operator,
                                        OrganizationDirectory.Snapshot directory) {
        if (folder == null || player == null) return DENIED;
        if (operator) return new FolderAccess(Kind.OP, ALL);
        if (folder.ownerUuid().equals(player)) return new FolderAccess(Kind.OWNER, ALL);

        OrganizationId id = folder.organizationId();
        if (id != null) {
            if (directory == null) return DENIED;
            var organization = directory.organizations().stream().filter(o -> id.equals(o.id())).findFirst();
            if (organization.isEmpty() || organization.get().status() == OrganizationStatus.TOMBSTONED) {
                return DENIED;
            }
            if (directory.memberships().stream().anyMatch(m ->
                    id.equals(m.organizationId()) && player.equals(m.playerId()))) {
                int allowed = organization.get().status() == OrganizationStatus.ACTIVE ? ALL : Permission.READ.mask;
                return new FolderAccess(Kind.ORGANIZATION, folder.permissionBits() & allowed);
            }
        }
        return new FolderAccess(Kind.OTHERS, folder.permissionBits() >>> 3);
    }
}
