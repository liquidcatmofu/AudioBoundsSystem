package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import io.github.liquidcatmofu.authorization.api.AccessHandle;
import io.github.liquidcatmofu.authorization.api.ScopeKey;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/**
 * ABS standard authorization service used when the optional Permissions addon is not active.
 * Handles are opaque, transient, issuer-bound and revalidated against current stored state.
 */
public final class DefaultSpeechAuthorizationService implements SpeechAuthorizationService {
    public static final Duration DEFAULT_HANDLE_LIFETIME = Duration.ofSeconds(30);

    private final Supplier<ManagementStateSnapshot> snapshots;
    private final Duration lifetime;

    public DefaultSpeechAuthorizationService() {
        this(ManagementState::snapshot, DEFAULT_HANDLE_LIFETIME);
    }

    DefaultSpeechAuthorizationService(Supplier<ManagementStateSnapshot> snapshots, Duration lifetime) {
        if (snapshots == null || lifetime == null) {
            throw new IllegalArgumentException("authorization service dependencies are required");
        }
        if (lifetime.isZero() || lifetime.isNegative()) {
            throw new IllegalArgumentException("access handle lifetime must be positive");
        }
        this.snapshots = snapshots;
        this.lifetime = lifetime;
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
        ScopeKey key = AuthorizationMappings.scope(scope);
        ManagementStateSnapshot snapshot = snapshots.get();
        if (!operator && key.organizationId().isPresent()) {
            OrganizationStatus status = snapshot.content().organizations().stream()
                    .filter(value -> value.id().equals(key.organizationId().get()))
                    .map(Organization::status).findFirst().orElse(null);
            if (status == null) throw new SecurityException("ORGANIZATION_UNKNOWN");
            if (status == OrganizationStatus.TOMBSTONED) {
                throw new SecurityException("ORGANIZATION_TOMBSTONED");
            }
        }
        Handle delegate = new Handle(this, actor, key, operator,
                now.plus(lifetime), snapshot.revision());
        return SpeechAccessHandle.issued(delegate, scope, operator);
    }

    @Override
    public SpeechAuthorizationDecision check(SpeechAccessHandle access, SpeechPermission permission, Instant now) {
        SpeechAuthorizationDecision valid = validate(access, now);
        if (!valid.allowed()) return valid;
        if (permission == null) {
            return SpeechAuthorizationDecision.deny("PERMISSION_REQUIRED", "Permission is required");
        }
        Handle handle = (Handle) access.apiDelegate();
        if (permission == SpeechPermission.PRONUNCIATION_REVIEW
                || permission == SpeechPermission.CATALOG_REVIEW) {
            return SpeechAuthorizationDecision.deny("REVIEW_WORKFLOW_UNAVAILABLE",
                    "Review workflow is provided by the ABS Permissions addon");
        }
        if (handle.operator) {
            return SpeechAuthorizationDecision.allow();
        }
        ManagementStateSnapshot snapshot;
        try {
            snapshot = snapshots.get();
        } catch (RuntimeException failure) {
            return SpeechAuthorizationDecision.deny(
                    "AUTHORIZATION_STATE_UNAVAILABLE", "Authorization state is unavailable");
        }
        AuthorizationScope developerScope = AuthorizationMappings.scope(handle.key);
        return evaluate(snapshot, new SpeechAuthorizationRequest(handle.actor, false,
                developerScope, permission, now,
                StandardEditingPolicy.handleDescriptor(developerScope)));
    }

    @Override
    public SpeechAuthorizationDecision evaluate(ManagementStateSnapshot snapshot,
                                                SpeechAuthorizationRequest request) {
        try {
            return StandardEditingPolicy.evaluate(snapshot, request);
        } catch (RuntimeException failure) {
            return SpeechAuthorizationDecision.deny(
                    "AUTHORIZATION_EVALUATION_FAILED", "Authorization evaluation failed");
        }
    }

    @Override
    public SpeechAuthorizationDecision checkUnowned(SpeechActorRef actor, boolean operator,
                                                    SpeechPermission permission, Instant now) {
        if (actor == null || permission == null || now == null) {
            return SpeechAuthorizationDecision.deny(
                    "AUTHORIZATION_CONTEXT_REQUIRED", "Authorization context is required");
        }
        if (permission == SpeechPermission.PRONUNCIATION_REVIEW
                || permission == SpeechPermission.CATALOG_REVIEW) {
            return SpeechAuthorizationDecision.deny("REVIEW_WORKFLOW_UNAVAILABLE",
                    "Review workflow is provided by the ABS Permissions addon");
        }
        if (operator) return SpeechAuthorizationDecision.allow();
        if (permission == SpeechPermission.WORLD_OBJECT_VIEW
                || permission == SpeechPermission.WORLD_OBJECT_TRIGGER) {
            return SpeechAuthorizationDecision.allow();
        }
        if (permission == SpeechPermission.WORLD_OBJECT_TRANSFER) {
            return SpeechAuthorizationDecision.deny("OWNERSHIP_TRANSFER_REQUIRES_PERMISSIONS_ADDON",
                    "Ownership transfer is provided by the ABS Permissions addon");
        }
        if (WorldOwnershipConfig.allowEditOthers()) {
            return SpeechAuthorizationDecision.allow();
        }
        return SpeechAuthorizationDecision.deny(
                "WORLD_OBJECT_UNOWNED", "World object has no initialized owner");
    }

    @Override
    public SpeechActorRef actor(SpeechAccessHandle access, Instant now) {
        requireValid(access, now);
        return ((Handle) access.apiDelegate()).actor;
    }

    @Override
    public AuthorizationScope scope(SpeechAccessHandle access, Instant now) {
        requireValid(access, now);
        return AuthorizationMappings.scope(((Handle) access.apiDelegate()).key);
    }

    @Override
    public boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy,
                             AuthorizationScope requestScope, Instant now) {
        SpeechAuthorizationDecision valid = validate(access, now);
        if (!valid.allowed()) return false;
        Handle handle = (Handle) access.apiDelegate();
        if (handle.operator) return true;
        if (submittedBy == null || requestScope == null) return false;
        if (!handle.actor.equals(submittedBy)) return false;
        try {
            return handle.key.equals(AuthorizationMappings.scope(requestScope));
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private SpeechAuthorizationDecision validate(SpeechAccessHandle access, Instant now) {
        if (access == null) {
            return SpeechAuthorizationDecision.deny("ACCESS_HANDLE_REQUIRED", "Access handle is required");
        }
        if (now == null) {
            return SpeechAuthorizationDecision.deny(
                    "AUTHORIZATION_TIME_REQUIRED", "Authorization time is required");
        }
        AccessHandle delegate = access.apiDelegate();
        if (!(delegate instanceof Handle handle) || handle.issuer != this) {
            return SpeechAuthorizationDecision.deny(
                    "ACCESS_HANDLE_FOREIGN", "Access handle has another issuer");
        }
        if (!now.isBefore(handle.expiresAt)) {
            return SpeechAuthorizationDecision.deny("ACCESS_HANDLE_EXPIRED", "Access handle has expired");
        }
        return SpeechAuthorizationDecision.allow();
    }

    private void requireValid(SpeechAccessHandle access, Instant now) {
        SpeechAuthorizationDecision decision = validate(access, now);
        if (!decision.allowed()) {
            throw new SecurityException(decision.code() + ": " + decision.message());
        }
    }

    private record Handle(DefaultSpeechAuthorizationService issuer, SpeechActorRef actor,
                          ScopeKey key, boolean operator, Instant expiresAt,
                          long grantRevision) implements AccessHandle {
    }
}
