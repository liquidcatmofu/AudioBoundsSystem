package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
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

        public int mask() { return mask; }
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

    /** A block never borrows an operator flag, role or grant. */
    public static FolderAccess execution(LibraryFolder folder, WorldObjectOwner owner,
                                         OrganizationDirectory.Snapshot directory) {
        if (owner == null || folder == null) return DENIED;
        if (owner.kind() == WorldObjectOwner.Kind.PERSONAL)
            return evaluate(folder, owner.playerId().orElseThrow(), false, directory);
        OrganizationId subject = owner.organizationId().orElse(null);
        OrganizationId linked = folder.organizationId();
        if (subject != null && !known(directory, subject) || linked != null && !known(directory, linked))
            return DENIED;
        if (subject != null && subject.equals(linked)) {
            boolean active = directory.organizations().stream()
                    .anyMatch(o -> subject.equals(o.id()) && o.status() == OrganizationStatus.ACTIVE);
            return new FolderAccess(Kind.ORGANIZATION, folder.permissionBits() & (active ? ALL : Permission.READ.mask));
        }
        return new FolderAccess(Kind.OTHERS, folder.permissionBits() >>> 3);
    }

    private static boolean known(OrganizationDirectory.Snapshot directory, OrganizationId id) {
        return directory != null && directory.organizations().stream()
                .anyMatch(o -> id.equals(o.id()) && o.status() != OrganizationStatus.TOMBSTONED);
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
