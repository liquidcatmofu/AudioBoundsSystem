package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.library.FolderAccess;
import io.github.liquidcatmofu.abs.library.LibraryFolder;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.util.UUID;

/** Fails closed when a registered provider's Library policy throws. */
final class GuardedLibraryPolicy implements LibraryPolicy {
    private final LibraryPolicy delegate;

    GuardedLibraryPolicy(LibraryPolicy delegate) {
        this.delegate = delegate;
    }

    @Override
    public String id() {
        try {
            return delegate.id();
        } catch (RuntimeException failure) {
            log("id", failure);
            return "abs-failed";
        }
    }

    @Override
    public FolderAccess evaluate(LibraryFolder folder, UUID player, boolean operator,
                                 OrganizationDirectory.Snapshot directory) {
        try {
            FolderAccess result = delegate.evaluate(folder, player, operator, directory);
            return result == null ? FolderAccess.DENIED : result;
        } catch (RuntimeException failure) {
            log("evaluate", failure);
            return FolderAccess.DENIED;
        }
    }

    @Override
    public FolderAccess execution(LibraryFolder folder, WorldObjectOwner owner,
                                  OrganizationDirectory.Snapshot directory) {
        try {
            FolderAccess result = delegate.execution(folder, owner, directory);
            return result == null ? FolderAccess.DENIED : result;
        } catch (RuntimeException failure) {
            log("execution", failure);
            return FolderAccess.DENIED;
        }
    }

    @Override
    public boolean supportsAclManagement() {
        try {
            return delegate.supportsAclManagement();
        } catch (RuntimeException failure) {
            log("supportsAclManagement", failure);
            return false;
        }
    }

    private void log(String operation, Throwable failure) {
        AudioBoundsSystem.LOGGER.error(
                "ABS: authorization provider Library policy failed during {}; denying access",
                operation, failure);
    }
}
