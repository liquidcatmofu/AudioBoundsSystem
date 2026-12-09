package io.github.liquidcatmofu.authorization.core;

import io.github.liquidcatmofu.authorization.api.*;
import io.github.liquidcatmofu.abs.authorization.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Stateless evaluation over host snapshots. Owns only immutable configuration and its capability issuer. */
public final class StandardAuthorizationService implements AuthorizationService {
    private final Supplier<AuthorizationState> states;
    private final Map<String,Set<PermissionId>> roles;
    private final Set<PermissionId> permissions;
    private final AuthorizationPolicy policy;
    private final Duration lifetime;

    public StandardAuthorizationService(Supplier<AuthorizationState> states, Map<String,Set<PermissionId>> roles,
                                        Set<PermissionId> permissions, AuthorizationPolicy policy, Duration lifetime) {
        if (states == null || roles == null || permissions == null || policy == null || lifetime == null) {
            throw new IllegalArgumentException("authorization service dependencies are required");
        }
        if (lifetime.isZero() || lifetime.isNegative()) throw new IllegalArgumentException("access handle lifetime must be positive");
        this.states = states;
        Map<String,Set<PermissionId>> copy = new HashMap<>();
        roles.forEach((key,value) -> copy.put(key, Set.copyOf(value)));
        this.roles = Map.copyOf(copy);
        this.permissions = Set.copyOf(permissions);
        this.policy = policy;
        this.lifetime = lifetime;
    }

    public AccessHandle issueHandle(SpeechActorRef actor, ScopeKey scope, Instant now) {
        return issueAuthenticatedHandle(actor, scope, false, now);
    }

    /** Hosting composition layer only: authority must come from an authenticated execution context. */
    public AccessHandle issueAuthenticatedHandle(SpeechActorRef actor, ScopeKey scope, boolean operator, Instant now) {
        if (actor == null || scope == null || now == null) throw new IllegalArgumentException("actor, scope and issue time are required");
        if (!policy.supports(scope)) throw new SecurityException("SCOPE_UNSUPPORTED");
        AuthorizationState state = states.get();
        if (!operator && scope.organizationId().isPresent()) {
            OrganizationStatus status = status(state.content(), scope).orElseThrow(() -> new SecurityException("ORGANIZATION_UNKNOWN"));
            if (status == OrganizationStatus.TOMBSTONED) throw new SecurityException("ORGANIZATION_TOMBSTONED");
        }
        return new Handle(this, actor, scope, operator, now.plus(lifetime), state.revision());
    }

    public SpeechAuthorizationDecision check(AccessHandle access, PermissionId permission, Instant now) {
        SpeechAuthorizationDecision valid = validate(access, now);
        if (!valid.allowed()) return valid;
        Handle handle = (Handle) access;
        if (permission == null) return deny("PERMISSION_REQUIRED", "Permission is required");
        if (!permissions.contains(permission)) return deny("PERMISSION_UNKNOWN", "Permission is not registered");
        if (handle.operator) return SpeechAuthorizationDecision.allow();
        return evaluate(states.get(), handle.actor, false, handle.scope, permission, now);
    }

    /** Pure commit-time reauthorization: must use exactly the state passed to the mutation. */
    public SpeechAuthorizationDecision evaluate(AuthorizationState state, SpeechActorRef actor, boolean operator,
                                                ScopeKey scope, PermissionId permission, Instant now) {
        return evaluate(state.content(), actor, operator, scope, permission, now);
    }
    public SpeechAuthorizationDecision evaluate(AuthorizationContent state, SpeechActorRef actor, boolean operator,
                                                ScopeKey scope, PermissionId permission, Instant now) {
        if (actor == null || scope == null || now == null) return deny("AUTHORIZATION_CONTEXT_REQUIRED", "Authorization context is required");
        if (permission == null) return deny("PERMISSION_REQUIRED", "Permission is required");
        if (!permissions.contains(permission)) return deny("PERMISSION_UNKNOWN", "Permission is not registered");
        if (!policy.supports(scope)) return deny("SCOPE_UNSUPPORTED", "Scope is not supported");
        if (operator) return SpeechAuthorizationDecision.allow();
        if (scope.organizationId().isPresent()) {
            OrganizationStatus status = status(state, scope).orElse(null);
            if (status == null) return deny("ORGANIZATION_UNKNOWN", "Organization does not exist");
            if (status == OrganizationStatus.TOMBSTONED) return deny("ORGANIZATION_TOMBSTONED", "Organization is tombstoned");
            if (status == OrganizationStatus.ARCHIVED && !policy.allowedWhenArchived(permission)) {
                return deny("ORGANIZATION_ARCHIVED", "Archived organization is read and prepared-play only");
            }
        }
        SpeechAuthorizationDecision resource = policy.resourceDecision(actor, scope, permission);
        if (resource != null) return resource;
        if (actor.type() == SpeechActorType.PLAYER && scope.organizationId().isPresent()) {
            UUID player = null;
            try { player = UUID.fromString(actor.subjectId()); } catch (IllegalArgumentException ignored) {}
            final UUID id = player;
            if (id != null && state.memberships().stream()
                    .filter(m -> m.organizationId().equals(scope.organizationId().orElseThrow()) && m.playerId().equals(id))
                    .flatMap(m -> m.roles().stream()).flatMap(role -> roles.getOrDefault(role, Set.of()).stream())
                    .anyMatch(permission::equals)) return SpeechAuthorizationDecision.allow();
        }
        if (state.grants().stream().anyMatch(grant -> grant.actor().equals(actor) && grant.scope().equals(scope)
                && grant.permissions().contains(permission) && grant.isActiveAt(now))) return SpeechAuthorizationDecision.allow();
        return deny("PERMISSION_DENIED", "Actor does not have permission for this scope");
    }

    public SpeechActorRef actor(AccessHandle access, Instant now) { requireValid(access, now); return access.actor(); }
    public ScopeKey scope(AccessHandle access, Instant now) { requireValid(access, now); return ((Handle)access).scope; }
    public boolean canActFor(AccessHandle access, SpeechActorRef submittedBy, ScopeKey requestScope,
                             PermissionId management, Instant now) {
        if (!validate(access, now).allowed()) return false;
        Handle handle = (Handle) access;
        if (handle.operator) return true;
        if (!handle.scope.equals(requestScope)) return false;
        return handle.actor.equals(submittedBy) || check(access, management, now).allowed();
    }
    private Optional<OrganizationStatus> status(AuthorizationContent state, ScopeKey scope) {
        return state.organizations().stream().filter(o -> scope.organizationId().filter(o.id()::equals).isPresent())
                .map(Organization::status).findFirst();
    }
    private SpeechAuthorizationDecision validate(AccessHandle access, Instant now) {
        if (access == null) return deny("ACCESS_HANDLE_REQUIRED", "Access handle is required");
        if (now == null) return deny("AUTHORIZATION_TIME_REQUIRED", "Authorization time is required");
        if (!(access instanceof Handle handle) || handle.issuer != this) return deny("ACCESS_HANDLE_FOREIGN", "Access handle has another issuer");
        if (!now.isBefore(handle.expiresAt)) return deny("ACCESS_HANDLE_EXPIRED", "Access handle has expired");
        return SpeechAuthorizationDecision.allow();
    }
    private void requireValid(AccessHandle access, Instant now) {
        SpeechAuthorizationDecision decision = validate(access, now);
        if (!decision.allowed()) throw new SecurityException(decision.code() + ": " + decision.message());
    }
    private static SpeechAuthorizationDecision deny(String code, String message) { return SpeechAuthorizationDecision.deny(code, message); }
    private record Handle(StandardAuthorizationService issuer, SpeechActorRef actor, ScopeKey scope,
                          boolean operator, Instant expiresAt, long grantRevision) implements AccessHandle {}
}
