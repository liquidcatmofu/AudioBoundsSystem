package io.github.liquidcatmofu.abs.authorization;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;
/** Lifecycle-bound ABS connection contracts, registered alongside the authorization service. */
public interface ManagementServices {
    OrganizationManagement organizations();
    PublicGrantManagement grants();
    OwnershipTransferOperations transfers();
    OrganizationDirectory directory();
}
