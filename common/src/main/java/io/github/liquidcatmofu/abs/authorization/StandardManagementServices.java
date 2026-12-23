package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.time.Instant;
import java.util.List;

/** Standard-mode management surface: legacy data stays readable, permission management is unavailable. */
final class StandardManagementServices implements ManagementServices {
    static final StandardManagementServices INSTANCE = new StandardManagementServices();

    private StandardManagementServices() {}

    static StandardManagementServices create() {
        return new StandardManagementServices();
    }

    @Override
    public OrganizationManagement organizations() {
        return UnavailableManagement.ORGANIZATIONS;
    }

    @Override
    public PublicGrantManagement grants() {
        return UnavailableManagement.GRANTS;
    }

    @Override
    public OwnershipTransferOperations transfers() {
        return ReadOnlyTransfers.INSTANCE;
    }

    @Override
    public ReviewOperations reviews() {
        throw featureUnavailable("review",
                "Review workflow is provided by the ABS Permissions addon");
    }

    @Override
    public OrganizationDirectory directory() {
        return () -> {
            ManagementStateContent content = ManagementState.snapshot().content();
            return new OrganizationDirectory.Snapshot(content.organizations(),
                    content.memberships().stream().map(AuthorizationMappings::membership).toList());
        };
    }

    static AuthorizationFeatureUnavailableException featureUnavailable(String feature, String message) {
        return new AuthorizationFeatureUnavailableException(codeFor(feature), message);
    }

    static String codeFor(String feature) {
        return switch (feature) {
            case "organization" -> "ORGANIZATION_MANAGEMENT_UNAVAILABLE";
            case "grants" -> "PUBLIC_GRANT_MANAGEMENT_UNAVAILABLE";
            case "transfer" -> "OWNERSHIP_TRANSFER_UNAVAILABLE";
            case "library_acl" -> "LIBRARY_ACL_MANAGEMENT_UNAVAILABLE";
            case "review" -> "REVIEW_WORKFLOW_UNAVAILABLE";
            default -> "PERMISSIONS_ADDON_REQUIRED";
        };
    }

    private enum UnavailableManagement implements OrganizationManagement, PublicGrantManagement {
        ORGANIZATIONS, GRANTS;

        @Override
        public Organization create(SpeechActorRef actor, boolean operator, OrganizationId id, String name) {
            throw StandardManagementServices.featureUnavailable("organization",
                    "Organization management is provided by the ABS Permissions addon");
        }

        @Override
        public Organization archive(SpeechActorRef actor, boolean operator, OrganizationId id, String reason) {
            throw StandardManagementServices.featureUnavailable("organization",
                    "Organization management is provided by the ABS Permissions addon");
        }

        @Override
        public OrganizationMembership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id,
                                                    java.util.UUID player,
                                                    java.util.Set<OrganizationRole> roles, Instant now) {
            throw StandardManagementServices.featureUnavailable("organization",
                    "Organization management is provided by the ABS Permissions addon");
        }

        @Override
        public OrganizationMembership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id,
                                                    java.util.UUID player,
                                                    java.util.Set<OrganizationRole> roles,
                                                    java.util.Set<OrganizationRole> expectedRoles, Instant now) {
            throw StandardManagementServices.featureUnavailable("organization",
                    "Organization management is provided by the ABS Permissions addon");
        }

        @Override
        public void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id,
                                     java.util.UUID player, Instant now, String reason) {
            throw StandardManagementServices.featureUnavailable("organization",
                    "Organization management is provided by the ABS Permissions addon");
        }

        @Override
        public void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id,
                                     java.util.UUID player, Instant now, String reason,
                                     java.util.Set<OrganizationRole> expectedRoles) {
            throw StandardManagementServices.featureUnavailable("organization",
                    "Organization management is provided by the ABS Permissions addon");
        }

        @Override
        public List<OrganizationMembership> listMemberships(SpeechActorRef actor, boolean operator,
                                                            OrganizationId id, Instant now) {
            throw StandardManagementServices.featureUnavailable("organization",
                    "Organization management is provided by the ABS Permissions addon");
        }

        @Override
        public AuthorizationGrant grant(SpeechActorRef operator, boolean operatorAuthority,
                                        SpeechActorRef subject, java.util.Set<SpeechPermission> permissions,
                                        Instant now, java.util.Optional<Instant> expiresAt,
                                        java.util.Optional<String> reason) {
            throw StandardManagementServices.featureUnavailable("grants",
                    "Public grants are provided by the ABS Permissions addon");
        }

        @Override
        public AuthorizationGrant revoke(SpeechActorRef operator, boolean operatorAuthority,
                                         java.util.UUID grantId, java.util.Optional<String> reason) {
            throw StandardManagementServices.featureUnavailable("grants",
                    "Public grants are provided by the ABS Permissions addon");
        }

        @Override
        public List<AuthorizationGrant> list(SpeechActorRef operator, boolean operatorAuthority) {
            throw StandardManagementServices.featureUnavailable("grants",
                    "Public grants are provided by the ABS Permissions addon");
        }
    }

    private enum ReadOnlyTransfers implements OwnershipTransferOperations {
        INSTANCE;

        @Override
        public OwnershipTransferRequest request(SpeechActorRef actor, boolean operator, WorldObjectIdentity identity,
                                                WorldObjectOwner target, Instant now, java.time.Duration expiry) {
            throw unavailable();
        }

        @Override
        public OwnershipTransferRequest accept(java.util.UUID requestId, SpeechActorRef actor,
                                               boolean operator, Instant now) {
            throw unavailable();
        }

        @Override
        public OwnershipTransferRequest reject(java.util.UUID requestId, SpeechActorRef actor,
                                               boolean operator, Instant now, String reason) {
            throw unavailable();
        }

        @Override
        public OwnershipTransferRequest cancel(java.util.UUID requestId, SpeechActorRef actor,
                                               boolean operator, Instant now) {
            throw unavailable();
        }

        @Override
        public List<OwnershipTransferRequest> expireDue(SpeechActorRef systemActor, Instant now) {
            throw unavailable();
        }

        @Override
        public WorldObjectIdentity complete(java.util.UUID requestId, SpeechActorRef systemActor,
                                            WorldObjectIdentity currentIdentity, Instant now) {
            throw unavailable();
        }

        @Override
        public WorldObjectIdentity completeWithOperatorOverride(java.util.UUID requestId,
                                                                SpeechActorRef operatorActor,
                                                                boolean operator,
                                                                WorldObjectIdentity currentIdentity,
                                                                Instant now, String reason) {
            throw unavailable();
        }

        @Override
        public List<OwnershipTransferRequest> completedFor(WorldObjectId objectId) {
            return ManagementState.snapshot().content().ownershipTransfers().stream()
                    .filter(value -> value.objectId().equals(objectId))
                    .filter(value -> value.status() == OwnershipTransferStatus.COMPLETED)
                    .toList();
        }

        @Override
        public List<OwnershipTransferRequest> visibleActive(SpeechActorRef actor, boolean operator, Instant now) {
            return List.of();
        }

        private static AuthorizationFeatureUnavailableException unavailable() {
            return StandardManagementServices.featureUnavailable("transfer",
                    "Ownership transfer is provided by the ABS Permissions addon");
        }
    }
}
