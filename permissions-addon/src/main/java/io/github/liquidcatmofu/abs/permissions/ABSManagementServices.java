package io.github.liquidcatmofu.abs.permissions;
import io.github.liquidcatmofu.abs.authorization.*;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;
/** Service composition only. Contains no domain state and starts no workers. */
record ABSManagementServices(OrganizationManagement organizations, PublicGrantManagement grants,
        OwnershipTransferOperations transfers, OrganizationDirectory directory) implements ManagementServices {
    static ManagementServices create(SpeechAuthorizationService authorization) {
        return new ABSManagementServices(new OrganizationManagementService(authorization), new PublicGrantManagementService(),
                new OwnershipTransferService(authorization), () -> {
                    var content = ManagementState.snapshot().content();
                    return new OrganizationDirectory.Snapshot(content.organizations(),
                            content.memberships().stream().map(AuthorizationMappings::membership).toList());
                });
    }
}



