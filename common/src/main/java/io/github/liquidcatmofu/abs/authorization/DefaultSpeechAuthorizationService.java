package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.authorization.api.*;
import io.github.liquidcatmofu.authorization.core.StandardAuthorizationService;
import java.time.*;
import java.util.function.Supplier;
/** ABS compatibility facade. Generic checks and capability validation are delegated to core. */
public final class DefaultSpeechAuthorizationService implements SpeechAuthorizationService {
    public static final Duration DEFAULT_HANDLE_LIFETIME = Duration.ofSeconds(30);
    private final StandardAuthorizationService delegate;
    public DefaultSpeechAuthorizationService() { this(ManagementState::snapshot, DEFAULT_HANDLE_LIFETIME); }
    DefaultSpeechAuthorizationService(Supplier<ManagementStateSnapshot> snapshots, Duration lifetime) {
        if (snapshots == null || lifetime == null) throw new IllegalArgumentException("authorization service dependencies are required");
        delegate = AuthorizationComposition.engine(() -> AuthorizationMappings.state(snapshots.get()), lifetime);
    }
    public SpeechAccessHandle issueHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
        return issue(actor, scope, false, now);
    }
    public SpeechAccessHandle issueOperatorHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
        return issue(actor, scope, true, now);
    }
    private SpeechAccessHandle issue(SpeechActorRef actor, AuthorizationScope scope, boolean operator, Instant now) {
        if (actor == null || scope == null || now == null) throw new IllegalArgumentException("actor, scope and issue time are required");
        return new SpeechAccessHandle(delegate.issueAuthenticatedHandle(actor, AuthorizationMappings.scope(scope), operator, now), scope, operator);
    }
    private AccessHandle unwrap(SpeechAccessHandle access) { return access == null ? null : access.delegate() == null ? access : access.delegate(); }
    public SpeechAuthorizationDecision check(SpeechAccessHandle access, SpeechPermission permission, Instant now) {
        return delegate.check(unwrap(access), AuthorizationMappings.permission(permission), now);
    }
    public SpeechActorRef actor(SpeechAccessHandle access, Instant now) { return delegate.actor(unwrap(access), now); }
    public AuthorizationScope scope(SpeechAccessHandle access, Instant now) {
        return AuthorizationMappings.scope(delegate.scope(unwrap(access), now));
    }
    public boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy, AuthorizationScope scope, Instant now) {
        return delegate.canActFor(unwrap(access), submittedBy, scope == null ? null : AuthorizationMappings.scope(scope),
                AuthorizationMappings.permission(SpeechPermission.PREPARATION_JOB_MANAGE), now);
    }
}
