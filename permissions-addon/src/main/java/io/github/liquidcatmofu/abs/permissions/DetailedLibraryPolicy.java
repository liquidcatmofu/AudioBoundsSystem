package io.github.liquidcatmofu.abs.permissions;

import io.github.liquidcatmofu.abs.authorization.LibraryPolicy;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.library.FolderAccess;
import io.github.liquidcatmofu.abs.library.LibraryFolder;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.util.UUID;

/** Detailed static Library ACL policy (OP -> Owner -> Organization -> Others). */
public final class DetailedLibraryPolicy implements LibraryPolicy {
    @Override
    public String id() {
        return "abs_permissions";
    }

    @Override
    public FolderAccess evaluate(LibraryFolder folder, UUID player, boolean operator,
                                 OrganizationDirectory.Snapshot directory) {
        return FolderAccess.evaluate(folder, player, operator, directory);
    }

    @Override
    public FolderAccess execution(LibraryFolder folder, WorldObjectOwner owner,
                                  OrganizationDirectory.Snapshot directory) {
        return FolderAccess.execution(folder, owner, directory);
    }

    @Override
    public boolean supportsAclManagement() {
        return true;
    }
}
