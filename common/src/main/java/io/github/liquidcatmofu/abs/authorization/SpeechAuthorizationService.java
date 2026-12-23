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

    /**
     * Pure evaluation against an exact host snapshot. Commit-time rechecks and initial checks
     * must use the same policy logic. Unsupported providers fail closed.
     */
    default SpeechAuthorizationDecision evaluate(ManagementStateSnapshot snapshot,
                                                 SpeechAuthorizationRequest request) {
        return SpeechAuthorizationDecision.deny(
                "AUTHORIZATION_EVALUATOR_UNAVAILABLE", "Authorization provider cannot evaluate snapshots");
    }

    /** Ownerless/uninitialized world-object operations have no object scope to issue. */
    default SpeechAuthorizationDecision checkUnowned(SpeechActorRef actor, boolean operator,
                                                    SpeechPermission permission, Instant now) {
        if (operator) return SpeechAuthorizationDecision.allow();
        return SpeechAuthorizationDecision.deny(
                "WORLD_OBJECT_UNOWNED", "World object has no initialized owner");
    }
}
