package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;
import java.text.Normalizer;
import java.util.List;
import java.util.Optional;

/**
 * Resource-scope derivation and commit-time authorization helpers shared by Dynamic Speech
 * Catalog and pronunciation management. Scope is always derived from ScopedSemanticId.
 */
public final class SpeechResourceAuthorization {
    private SpeechResourceAuthorization() {}

    /** True only for the two canonical scope prefixes; anything else is an unscoped legacy id. */
    public static boolean isLegacyUnscoped(String semanticId) {
        if (semanticId == null) return false;
        String normalized = Normalizer.normalize(semanticId.strip(), Normalizer.Form.NFC);
        return !normalized.startsWith("public:") && !normalized.startsWith("org.");
    }

    /** Parses a scoped id, rejecting unscoped legacy values and malformed prefixed values. */
    public static ScopedSemanticId requireScoped(String semanticId) {
        if (semanticId == null) throw new IllegalArgumentException("semantic id is required");
        if (isLegacyUnscoped(semanticId)) {
            throw new IllegalArgumentException("unscoped legacy semantic id is only available to OP recovery");
        }
        ScopedSemanticId parsed = ScopedSemanticId.parse(semanticId);
        if (!parsed.value().equals(semanticId)) throw new IllegalArgumentException("noncanonical semantic id");
        return parsed;
    }

    /** Parses an id stored in existing state. Legacy values return empty; malformed prefixed values fail. */
    public static Optional<ScopedSemanticId> parseStored(String semanticId) {
        if (semanticId == null) throw new IllegalArgumentException("semantic id is required");
        if (isLegacyUnscoped(semanticId)) return Optional.empty();
        return Optional.of(requireScoped(semanticId));
    }

    /** Derives and validates the known organization scope for a new/updated resource. */
    public static SpeechScope requireKnownScope(ManagementStateContent content, String semanticId) {
        if (content == null) throw new IllegalArgumentException("management content is required");
        ScopedSemanticId id = requireScoped(semanticId);
        return requireKnownScope(content, id.scope());
    }

    public static SpeechScope requireKnownScope(ManagementStateContent content, SpeechScope scope) {
        if (content == null || scope == null) throw new IllegalArgumentException("scope is required");
        if (scope.kind() == SpeechScope.Kind.ORGANIZATION) {
            OrganizationId organizationId = scope.organizationId().orElseThrow();
            if (content.organizations().stream().noneMatch(o -> o.id().equals(organizationId))) {
                throw new IllegalArgumentException("unknown organization: " + organizationId.value());
            }
        }
        return scope;
    }

    /** Scope derived from a stored id for lookup/restore/use; legacy ids are not normal resources. */
    public static SpeechScope requireStoredKnownScope(ManagementStateContent content, String semanticId) {
        ScopedSemanticId id = requireScoped(semanticId);
        return requireKnownScope(content, id.scope());
    }

    public static Optional<Organization> organization(ManagementStateContent content, SpeechScope scope) {
        if (scope == null || scope.kind() != SpeechScope.Kind.ORGANIZATION) return Optional.empty();
        OrganizationId id = scope.organizationId().orElseThrow();
        return content.organizations().stream().filter(o -> o.id().equals(id)).findFirst();
    }

    public static OrganizationStatus status(ManagementStateContent content, SpeechScope scope) {
        return organization(content, scope).map(Organization::status).orElse(null);
    }

    /** Normal mutations are never permitted in archived or tombstoned organizations. */
    public static void requireMutableLifecycle(ManagementStateContent content, SpeechScope scope) {
        if (scope.kind() != SpeechScope.Kind.ORGANIZATION) return;
        OrganizationStatus status = status(content, scope);
        if (status == null) throw new SecurityException("ORGANIZATION_UNKNOWN: organization does not exist");
        if (status == OrganizationStatus.TOMBSTONED) {
            throw new SecurityException("ORGANIZATION_TOMBSTONED: tombstoned organizations are history-only");
        }
        if (status == OrganizationStatus.ARCHIVED) {
            throw new SecurityException("ORGANIZATION_ARCHIVED: archived organizations are approved read-only");
        }
    }

    /** Approved reads remain available for archived organizations; tombstoned scopes are excluded. */
    public static boolean allowsApprovedReadLifecycle(ManagementStateContent content, SpeechScope scope) {
        if (scope.kind() != SpeechScope.Kind.ORGANIZATION) return true;
        OrganizationStatus status = status(content, scope);
        return status == OrganizationStatus.ACTIVE || status == OrganizationStatus.ARCHIVED;
    }

    /** Candidate/history reads require an active organization, unless OP explicitly inspects history. */
    public static boolean allowsCandidateReadLifecycle(ManagementStateContent content, SpeechScope scope) {
        if (scope.kind() != SpeechScope.Kind.ORGANIZATION) return true;
        return status(content, scope) == OrganizationStatus.ACTIVE;
    }

    public static SpeechAuthorizationScope speechScope(SpeechScope scope) {
        return new SpeechAuthorizationScope(scope);
    }

    public static void requireSuppliedScope(Optional<SpeechScope> supplied, SpeechScope derived) {
        if (supplied != null && supplied.isPresent() && !supplied.get().equals(derived)) {
            throw new IllegalArgumentException("supplied scope does not match semantic id scope");
        }
    }

    public static SpeechAuthorizationDecision decision(ManagementStateSnapshot snapshot,
                                                       SpeechActorRef actor, boolean operator,
                                                       AuthorizationScope scope,
                                                       SpeechPermission permission,
                                                       SpeechResourceDescriptor resource, Instant now) {
        if (snapshot == null || actor == null || scope == null || permission == null || now == null) {
            return SpeechAuthorizationDecision.deny(
                    "AUTHORIZATION_CONTEXT_REQUIRED", "Authorization context is required");
        }
        return SpeechAuthorizationServiceRegistry.evaluate(snapshot,
                new SpeechAuthorizationRequest(actor, operator, scope, permission, now, resource));
    }

    public static SpeechAuthorizationDecision decision(ManagementStateSnapshot snapshot,
                                                       SpeechActorRef actor, boolean operator,
                                                       SpeechScope scope, SpeechPermission permission,
                                                       SpeechResourceDescriptor resource, Instant now) {
        return decision(snapshot, actor, operator, speechScope(scope), permission, resource, now);
    }

    /** Compatibility overload without a concrete resource descriptor. */
    public static SpeechAuthorizationDecision decision(ManagementStateContent content,
                                                       SpeechActorRef actor, boolean operator,
                                                       AuthorizationScope scope,
                                                       SpeechPermission permission, Instant now) {
        if (content == null || actor == null || scope == null || permission == null || now == null) {
            return SpeechAuthorizationDecision.deny(
                    "AUTHORIZATION_CONTEXT_REQUIRED", "Authorization context is required");
        }
        ManagementStateSnapshot snapshot = new ManagementStateSnapshot(
                ManagementStateSnapshot.CURRENT_SCHEMA_VERSION, 0, Instant.EPOCH, content,
                List.of(), List.of());
        return decision(snapshot, actor, operator, scope, permission,
                SpeechResourceDescriptor.scopeOnly("content"), now);
    }

    public static SpeechAuthorizationDecision decision(ManagementStateContent content,
                                                       SpeechActorRef actor, boolean operator,
                                                       SpeechScope scope, SpeechPermission permission,
                                                       Instant now) {
        return decision(content, actor, operator, speechScope(scope), permission, now);
    }

    public static void requirePermission(ManagementStateSnapshot snapshot, SpeechActorRef actor,
                                         boolean operator, SpeechScope scope, SpeechPermission permission,
                                         SpeechResourceDescriptor resource, Instant now) {
        SpeechAuthorizationDecision decision = decision(snapshot, actor, operator, scope, permission,
                resource, now);
        if (!decision.allowed()) {
            throw new SecurityException(decision.code() + ": " + decision.message());
        }
    }

    public static void requirePermission(ManagementStateContent content, SpeechActorRef actor,
                                         boolean operator, SpeechScope scope, SpeechPermission permission,
                                         Instant now) {
        SpeechAuthorizationDecision decision = decision(content, actor, operator, scope, permission, now);
        if (!decision.allowed()) throw new SecurityException(decision.code() + ": " + decision.message());
    }
}
