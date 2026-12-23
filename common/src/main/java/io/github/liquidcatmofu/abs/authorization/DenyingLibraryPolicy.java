package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.library.FolderAccess;
import io.github.liquidcatmofu.abs.library.LibraryFolder;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.util.UUID;

/** Fail-closed Library policy used while a registered provider is failed or unavailable. */
final class DenyingLibraryPolicy implements LibraryPolicy {
    static final DenyingLibraryPolicy INSTANCE = new DenyingLibraryPolicy();

    private DenyingLibraryPolicy() {}

    @Override
    public String id() {
        return "abs-failed";
    }

    @Override
    public FolderAccess evaluate(LibraryFolder folder, UUID player, boolean operator,
                                 OrganizationDirectory.Snapshot directory) {
        return FolderAccess.DENIED;
    }

    @Override
    public FolderAccess execution(LibraryFolder folder, WorldObjectOwner owner,
                                  OrganizationDirectory.Snapshot directory) {
        return FolderAccess.DENIED;
    }
}
