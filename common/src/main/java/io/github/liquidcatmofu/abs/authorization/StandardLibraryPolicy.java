package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.library.FolderAccess;
import io.github.liquidcatmofu.abs.library.LibraryFolder;
import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.util.UUID;

/**
 * ABS standard-mode Library policy. Viewing and use remain available to authenticated players.
 * Editing (including CONFIGURE/delete operations) is restricted to the folder owner and OP when
 * {@code [editing] allow_edit_others = false}; when true all authenticated players may collaborate.
 * Existing folder ACL bits and organization links are preserved but do not add conditions in
 * standard mode.
 */
final class StandardLibraryPolicy implements LibraryPolicy {
    static final StandardLibraryPolicy INSTANCE = new StandardLibraryPolicy();

    private StandardLibraryPolicy() {}

    @Override
    public String id() {
        return "abs-standard";
    }

    @Override
    public FolderAccess evaluate(LibraryFolder folder, UUID player, boolean operator,
                                 OrganizationDirectory.Snapshot directory) {
        if (folder == null || player == null) return FolderAccess.DENIED;
        if (operator) return new FolderAccess(FolderAccess.Kind.OP, 7);
        if (folder.ownerUuid().equals(player)) {
            return new FolderAccess(FolderAccess.Kind.OWNER, 7);
        }
        if (WorldOwnershipConfig.allowEditOthers()) {
            return new FolderAccess(FolderAccess.Kind.OTHERS, 7);
        }
        return new FolderAccess(FolderAccess.Kind.OTHERS, FolderAccess.Permission.READ.mask());
    }

    @Override
    public FolderAccess execution(LibraryFolder folder, WorldObjectOwner owner,
                                  OrganizationDirectory.Snapshot directory) {
        if (folder == null || owner == null) return FolderAccess.DENIED;
        // Playback/use is not owner-restricted in ABS standard mode.
        return new FolderAccess(FolderAccess.Kind.OTHERS, FolderAccess.Permission.READ.mask());
    }
}
