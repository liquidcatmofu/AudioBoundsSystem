package io.github.liquidcatmofu.abs.authorization;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;
/** Lifecycle-bound ABS connection contracts, registered alongside the authorization service. */
public interface ManagementServices {
    OrganizationManagement organizations();
    PublicGrantManagement grants();
    OwnershipTransferOperations transfers();
    OrganizationDirectory directory();

    /** Review/approval workflow; only the optional Permissions addon supplies an implementation. */
    default ReviewOperations reviews() {
        throw new AuthorizationFeatureUnavailableException("REVIEW_WORKFLOW_UNAVAILABLE",
                "Review workflow is provided by the ABS Permissions addon");
    }
}
