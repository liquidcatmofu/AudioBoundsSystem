package io.github.liquidcatmofu.abs.permissions;

import io.github.liquidcatmofu.abs.authorization.*;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** Addon-owned management services bound to the per-world provider environment. */
final class PermissionsManagementServices implements ManagementServices {
    private final OrganizationManagement organizations;
    private final PublicGrantManagement grants;
    private final OwnershipTransferOperations transfers;
    private final OrganizationDirectory directory;
    private final ReviewOperations reviews;

    PermissionsManagementServices(PermissionsAuthorizationService authorization,
                                  AuthorizationProviderEnvironment environment) {
        this.organizations = new OrganizationManagementService(authorization,
                environment::snapshot, environment::transact);
        this.grants = new PublicGrantManagementService(environment::snapshot, environment::transact);
        this.transfers = new OwnershipTransferService(authorization,
                environment::snapshot, environment::transact);
        this.directory = () -> {
            ManagementStateContent content = environment.snapshot().content();
            return new OrganizationDirectory.Snapshot(content.organizations(),
                    content.memberships().stream().map(AuthorizationMappings::membership).toList());
        };
        this.reviews = new PermissionsReviewOperations(environment);
    }

    @Override
    public OrganizationManagement organizations() {
        return organizations;
    }

    @Override
    public PublicGrantManagement grants() {
        return grants;
    }

    @Override
    public OwnershipTransferOperations transfers() {
        return transfers;
    }

    @Override
    public OrganizationDirectory directory() {
        return directory;
    }

    @Override
    public ReviewOperations reviews() {
        return reviews;
    }
}
