package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.library.FolderAccess;
import io.github.liquidcatmofu.abs.library.LibraryFolder;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.util.UUID;

/** Static Library access policy selected by the active server session. */
public interface LibraryPolicy {
    String id();

    FolderAccess evaluate(LibraryFolder folder, UUID player, boolean operator,
                          OrganizationDirectory.Snapshot directory);

    FolderAccess execution(LibraryFolder folder, WorldObjectOwner owner,
                           OrganizationDirectory.Snapshot directory);

    default boolean supportsAclManagement() {
        return false;
    }
}
