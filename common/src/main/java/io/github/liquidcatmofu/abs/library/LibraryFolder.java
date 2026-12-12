package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.OrganizationId;

import java.util.UUID;

/** Immutable static Library metadata. Children copy these settings once, never on lookup. */
public record LibraryFolder(String id, String displayName, String parentId, UUID ownerUuid,
                            String ownerName, OrganizationId organizationId, int permissionBits, long revision) {
    public LibraryFolder {
        if (!ABSLibrary.isSafeId(id) || (parentId != null && !ABSLibrary.isSafeId(parentId))
                || id.equals(parentId) || displayName == null || displayName.isBlank()
                || ownerUuid == null || ownerName == null || (permissionBits & ~63) != 0 || revision < 0) {
            throw new IllegalArgumentException("Invalid static Library folder metadata");
        }
    }

    public static LibraryFolder root(UUID owner, String name) {
        return new LibraryFolder(UUID.randomUUID().toString(), name, null, owner, name, null, 0, 0);
    }

    LibraryFolder child(String name) {
        return new LibraryFolder(UUID.randomUUID().toString(), name, id, ownerUuid, ownerName,
                organizationId, permissionBits, 0);
    }

    public boolean isRoot() { return parentId == null; }

    public LibraryFolder renamed(String name) {
        return new LibraryFolder(id, name, parentId, ownerUuid, ownerName, organizationId,
                permissionBits, revision);
    }

    LibraryFolder nextRevision() {
        return new LibraryFolder(id, displayName, parentId, ownerUuid, ownerName, organizationId,
                permissionBits, Math.incrementExact(revision));
    }
}
