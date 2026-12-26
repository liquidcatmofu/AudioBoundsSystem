package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;

/** Denies every operation when a registered provider could not be initialized. */
final class FailingSpeechAuthorizationService implements SpeechAuthorizationService {
    private final String code;
    private final String message;

    FailingSpeechAuthorizationService(String providerId, String message) {
        this.code = "AUTHORIZATION_PROVIDER_UNAVAILABLE";
        this.message = "Authorization provider '" + providerId + "' is unavailable: "
                + (message == null || message.isBlank() ? "initialization failed" : message);
    }

    private SpeechAuthorizationDecision deny() {
        return SpeechAuthorizationDecision.deny(code, message);
    }

    @Override
    public SpeechAccessHandle issueHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
        throw new SecurityException(code + ": " + message);
    }

    @Override
    public SpeechAccessHandle issueOperatorHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
        throw new SecurityException(code + ": " + message);
    }

    @Override
    public SpeechAuthorizationDecision check(SpeechAccessHandle access, SpeechPermission permission, Instant now) {
        return deny();
    }

    @Override
    public SpeechAuthorizationDecision evaluate(ManagementStateSnapshot snapshot,
                                                SpeechAuthorizationRequest request) {
        return deny();
    }

    @Override
    public SpeechAuthorizationDecision checkUnowned(SpeechActorRef actor, boolean operator,
                                                    SpeechPermission permission, Instant now) {
        return deny();
    }

    @Override
    public SpeechActorRef actor(SpeechAccessHandle access, Instant now) {
        throw new SecurityException(code + ": " + message);
    }

    @Override
    public AuthorizationScope scope(SpeechAccessHandle access, Instant now) {
        throw new SecurityException(code + ": " + message);
    }

    @Override
    public boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy,
                             AuthorizationScope requestScope, Instant now) {
        return false;
    }
}
