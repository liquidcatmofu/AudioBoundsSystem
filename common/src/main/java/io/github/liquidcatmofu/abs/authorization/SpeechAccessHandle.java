package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;
import java.util.UUID;

/**
 * A short-lived, opaque authorization capability. Handles must never be persisted.
 */
public final class SpeechAccessHandle {
    private final UUID issuerId;
    private final UUID token;
    private final SpeechActorRef actor;
    private final AuthorizationScope scope;
    private final boolean operator;
    private final Instant expiresAt;
    private final long grantRevision;

    SpeechAccessHandle(UUID issuerId, UUID token, SpeechActorRef actor, AuthorizationScope scope,
                       boolean operator, Instant expiresAt, long grantRevision) {
        this.issuerId = issuerId;
        this.token = token;
        this.actor = actor;
        this.scope = scope;
        this.operator = operator;
        this.expiresAt = expiresAt;
        this.grantRevision = grantRevision;
    }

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
