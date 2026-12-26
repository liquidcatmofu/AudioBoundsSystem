package io.github.liquidcatmofu.abs.authorization;

import java.util.Optional;

/** Server-computed authorization capabilities. Clients must not infer these from local rules. */
public record AuthorizationCapabilities(
        boolean detailedAuthorization,
        boolean organizationManagement,
        boolean publicGrants,
        boolean ownershipTransfer,
        boolean libraryAcl,
        boolean reviewWorkflow,
        boolean allowEditOthers,
        String providerId,
        Optional<String> failureCode,
        Optional<String> failureMessage
) {
    public AuthorizationCapabilities {
        providerId = providerId == null || providerId.isBlank() ? "abs-standard" : providerId;
        failureCode = failureCode == null ? Optional.empty() : failureCode;
        failureMessage = failureMessage == null ? Optional.empty() : failureMessage;
    }

    public static AuthorizationCapabilities standard(boolean allowEditOthers) {
        return new AuthorizationCapabilities(false, false, false, false, false, false,
                allowEditOthers, "abs-standard", Optional.empty(), Optional.empty());
    }

    public static AuthorizationCapabilities detailed(String providerId) {
        return new AuthorizationCapabilities(true, true, true, true, true, true,
                false, providerId, Optional.empty(), Optional.empty());
    }

    public static AuthorizationCapabilities failed(String providerId, String code, String message) {
        return new AuthorizationCapabilities(false, false, false, false, false, false,
                false, providerId, Optional.ofNullable(code).filter(value -> !value.isBlank()),
                Optional.ofNullable(message));
    }

    public boolean failed() {
        return failureCode.isPresent() || failureMessage.isPresent();
    }

    public boolean hasDetailedFeature(String feature) {
        if (failed()) return false;
        return switch (feature) {
            case "organization" -> detailedAuthorization && organizationManagement;
            case "grants" -> detailedAuthorization && publicGrants;
            case "transfer" -> detailedAuthorization && ownershipTransfer;
            case "library_acl" -> detailedAuthorization && libraryAcl;
            case "review" -> detailedAuthorization && reviewWorkflow;
            default -> detailedAuthorization;
        };
    }
}
