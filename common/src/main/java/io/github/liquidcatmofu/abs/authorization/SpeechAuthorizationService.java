package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;

public interface SpeechAuthorizationService {
    SpeechAccessHandle issueHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now);

    /** Must only be called after the hosting server has authenticated its OP execution context. */
    SpeechAccessHandle issueOperatorHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now);

    SpeechAuthorizationDecision check(SpeechAccessHandle access, SpeechPermission permission, Instant now);

    SpeechActorRef actor(SpeechAccessHandle access, Instant now);

    AuthorizationScope scope(SpeechAccessHandle access, Instant now);

    boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy,
                      AuthorizationScope requestScope, Instant now);
}
