package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.AudioBoundsSystem;

/** Catches provider decision exceptions and fails closed with a diagnostic. */
final class GuardedSpeechAuthorizationService implements SpeechAuthorizationService {
    private final String providerId;
    private final SpeechAuthorizationService delegate;

    GuardedSpeechAuthorizationService(String providerId, SpeechAuthorizationService delegate) {
        this.providerId = providerId;
        this.delegate = delegate;
    }

    @Override
    public SpeechAccessHandle issueHandle(SpeechActorRef actor, AuthorizationScope scope, java.time.Instant now) {
        try {
            SpeechAccessHandle handle = delegate.issueHandle(actor, scope, now);
            if (handle == null) throw new IllegalStateException("provider returned no handle");
            return handle;
        } catch (SecurityException denied) {
            throw denied;
        } catch (RuntimeException failure) {
            throw failure("issue", failure);
        }
    }

    @Override
    public SpeechAccessHandle issueOperatorHandle(SpeechActorRef actor, AuthorizationScope scope,
                                                   java.time.Instant now) {
        try {
            SpeechAccessHandle handle = delegate.issueOperatorHandle(actor, scope, now);
            if (handle == null) throw new IllegalStateException("provider returned no handle");
            return handle;
        } catch (SecurityException denied) {
            throw denied;
        } catch (RuntimeException failure) {
            throw failure("issueOperator", failure);
        }
    }

    @Override
    public SpeechAuthorizationDecision check(SpeechAccessHandle access, SpeechPermission permission,
                                             java.time.Instant now) {
        try {
            SpeechAuthorizationDecision decision = delegate.check(access, permission, now);
            return decision == null ? failureDecision() : decision;
        } catch (RuntimeException failure) {
            log("check", failure);
            return failureDecision();
        }
    }

    @Override
    public SpeechAuthorizationDecision evaluate(ManagementStateSnapshot snapshot,
                                                SpeechAuthorizationRequest request) {
        try {
            SpeechAuthorizationDecision decision = delegate.evaluate(snapshot, request);
            return decision == null ? failureDecision() : decision;
        } catch (RuntimeException failure) {
            log("evaluate", failure);
            return failureDecision();
        }
    }

    @Override
    public SpeechAuthorizationDecision checkUnowned(SpeechActorRef actor, boolean operator,
                                                    SpeechPermission permission, java.time.Instant now) {
        try {
            SpeechAuthorizationDecision decision = delegate.checkUnowned(actor, operator, permission, now);
            return decision == null ? failureDecision() : decision;
        } catch (RuntimeException failure) {
            log("checkUnowned", failure);
            return failureDecision();
        }
    }

    @Override
    public SpeechActorRef actor(SpeechAccessHandle access, java.time.Instant now) {
        try {
            return delegate.actor(access, now);
        } catch (SecurityException denied) {
            throw denied;
        } catch (RuntimeException failure) {
            throw failure("actor", failure);
        }
    }

    @Override
    public AuthorizationScope scope(SpeechAccessHandle access, java.time.Instant now) {
        try {
            return delegate.scope(access, now);
        } catch (SecurityException denied) {
            throw denied;
        } catch (RuntimeException failure) {
            throw failure("scope", failure);
        }
    }

    @Override
    public boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy,
                             AuthorizationScope requestScope, java.time.Instant now) {
        try {
            return delegate.canCancel(access, submittedBy, requestScope, now);
        } catch (RuntimeException failure) {
            log("canCancel", failure);
            return false;
        }
    }

    private SpeechAuthorizationDecision failureDecision() {
        return SpeechAuthorizationDecision.deny("AUTHORIZATION_PROVIDER_FAILURE",
                "Authorization provider '" + providerId + "' failed; operation denied");
    }

    private SecurityException failure(String operation, Throwable cause) {
        log(operation, cause);
        return new SecurityException(
                "AUTHORIZATION_PROVIDER_FAILURE: " + providerId + " failed during " + operation, cause);
    }

    private void log(String operation, Throwable failure) {
        AudioBoundsSystem.LOGGER.error(
                "ABS: authorization provider '{}' threw during {}; denying operation",
                providerId, operation, failure);
    }
}
