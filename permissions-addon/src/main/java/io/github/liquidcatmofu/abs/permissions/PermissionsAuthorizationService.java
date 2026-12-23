package io.github.liquidcatmofu.abs.permissions;

import io.github.liquidcatmofu.abs.authorization.*;
import io.github.liquidcatmofu.authorization.api.AccessHandle;
import io.github.liquidcatmofu.authorization.core.StandardAuthorizationService;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/** Detailed authorization service backed by authorization-core. Owned only by the addon artifact. */
public final class PermissionsAuthorizationService implements SpeechAuthorizationService {
    private final StandardAuthorizationService delegate;

    public PermissionsAuthorizationService() {
        this(ManagementState::snapshot, Duration.ofSeconds(30));
    }

    public PermissionsAuthorizationService(Supplier<ManagementStateSnapshot> snapshots, Duration lifetime) {
        if (snapshots == null || lifetime == null) {
            throw new IllegalArgumentException("authorization service dependencies are required");
        }
        this.delegate = PermissionsComposition.engine(
                () -> AuthorizationMappings.state(snapshots.get()), lifetime);
    }

    public PermissionsAuthorizationService(AuthorizationProviderEnvironment environment) {
        this(environment::snapshot, Duration.ofSeconds(30));
    }

    @Override
    public SpeechAccessHandle issueHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
        return issue(actor, scope, false, now);
    }

    @Override
    public SpeechAccessHandle issueOperatorHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
        return issue(actor, scope, true, now);
    }

    private SpeechAccessHandle issue(SpeechActorRef actor, AuthorizationScope scope,
                                     boolean operator, Instant now) {
        if (actor == null || scope == null || now == null) {
            throw new IllegalArgumentException("actor, scope and issue time are required");
        }
        AccessHandle handle = delegate.issueAuthenticatedHandle(
                actor, AuthorizationMappings.scope(scope), operator, now);
        return SpeechAccessHandle.issued(handle, scope, operator);
    }

    @Override
    public SpeechAuthorizationDecision check(SpeechAccessHandle access, SpeechPermission permission, Instant now) {
        return delegate.check(unwrap(access),
                permission == null ? null : AuthorizationMappings.permission(permission), now);
    }

    @Override
    public SpeechAuthorizationDecision evaluate(ManagementStateSnapshot snapshot,
                                                SpeechAuthorizationRequest request) {
        if (snapshot == null || request == null) {
            return SpeechAuthorizationDecision.deny(
                    "AUTHORIZATION_CONTEXT_REQUIRED", "Authorization context is required");
        }
        try {
            return delegate.evaluate(AuthorizationMappings.state(snapshot).content(),
                    request.actor(), request.operator(),
                    AuthorizationMappings.scope(request.scope()),
                    request.permission() == null ? null : AuthorizationMappings.permission(request.permission()),
                    request.now());
        } catch (RuntimeException invalid) {
            return SpeechAuthorizationDecision.deny("SCOPE_UNSUPPORTED", "Scope is not supported");
        }
    }

    @Override
    public SpeechAuthorizationDecision checkUnowned(SpeechActorRef actor, boolean operator,
                                                    SpeechPermission permission, Instant now) {
        if (actor == null || permission == null || now == null) {
            return SpeechAuthorizationDecision.deny(
                    "AUTHORIZATION_CONTEXT_REQUIRED", "Authorization context is required");
        }
        if (operator) return SpeechAuthorizationDecision.allow();
        return SpeechAuthorizationDecision.deny(
                "WORLD_OBJECT_UNOWNED", "World object has no initialized owner");
    }

    @Override
    public SpeechActorRef actor(SpeechAccessHandle access, Instant now) {
        return delegate.actor(unwrap(access), now);
    }

    @Override
    public AuthorizationScope scope(SpeechAccessHandle access, Instant now) {
        return AuthorizationMappings.scope(delegate.scope(unwrap(access), now));
    }

    @Override
    public boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy,
                             AuthorizationScope requestScope, Instant now) {
        return delegate.canActFor(unwrap(access), submittedBy,
                requestScope == null ? null : AuthorizationMappings.scope(requestScope),
                AuthorizationMappings.permission(SpeechPermission.PREPARATION_JOB_MANAGE), now);
    }

    private static AccessHandle unwrap(SpeechAccessHandle access) {
        return access == null ? null : access.apiDelegate();
    }
}
