package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;
import java.util.UUID;

/**
 * A short-lived, opaque authorization capability. Handles must never be persisted.
 */
public final class SpeechAccessHandle implements io.github.liquidcatmofu.authorization.api.AccessHandle {
    private final io.github.liquidcatmofu.authorization.api.AccessHandle delegate;
    private final UUID issuerId;
    private final UUID token;
    private final SpeechActorRef actor;
    private final AuthorizationScope scope;
    private final boolean operator;
    private final Instant expiresAt;
    private final long grantRevision;

    SpeechAccessHandle(UUID issuerId, UUID token, SpeechActorRef actor, AuthorizationScope scope,
                       boolean operator, Instant expiresAt, long grantRevision) {
        this.delegate = null;
        this.issuerId = issuerId;
        this.token = token;
        this.actor = actor;
        this.scope = scope;
        this.operator = operator;
        this.expiresAt = expiresAt;
        this.grantRevision = grantRevision;
    }

    SpeechAccessHandle(io.github.liquidcatmofu.authorization.api.AccessHandle delegate, AuthorizationScope scope, boolean operator) {
        this.delegate = delegate;
        this.issuerId = null;
        this.token = null;
        this.actor = delegate.actor();
        this.scope = scope;
        this.operator = operator;
        this.expiresAt = delegate.expiresAt();
        this.grantRevision = delegate.grantRevision();
    }

    /**
     * Wraps a provider-issued generic capability for ABS callers. The capability is only accepted
     * by the service that issued the underlying delegate object.
     */
    public static SpeechAccessHandle issued(io.github.liquidcatmofu.authorization.api.AccessHandle delegate,
                                            AuthorizationScope scope, boolean operator) {
        if (delegate == null || scope == null) {
            throw new IllegalArgumentException("access delegate and scope are required");
        }
        return new SpeechAccessHandle(delegate, scope, operator);
    }

    io.github.liquidcatmofu.authorization.api.AccessHandle delegate() { return delegate; }

    public io.github.liquidcatmofu.authorization.api.AccessHandle apiDelegate() { return delegate; }

    UUID issuerId() {
        return issuerId;
    }

    UUID token() {
        return token;
    }

    AuthorizationScope scope() {
        return scope;
    }

    boolean operator() {
        return operator;
    }

    public SpeechActorRef actor() {
        return actor;
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public long grantRevision() {
        return grantRevision;
    }

    public boolean isExpiredAt(Instant instant) {
        if (instant == null) throw new IllegalArgumentException("instant is required");
        return !instant.isBefore(expiresAt);
    }

    @Override
    public String toString() {
        return "SpeechAccessHandle[actor=" + actor + ", expiresAt=" + expiresAt + ']';
    }
}
