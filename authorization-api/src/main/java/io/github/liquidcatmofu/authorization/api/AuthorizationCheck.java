package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationDecision;
import java.time.Instant;
/** Initial authenticated host check. Commit-time checks must instead use the transaction state evaluator. */
@FunctionalInterface
public interface AuthorizationCheck {
    SpeechAuthorizationDecision check(SpeechActorRef actor, boolean operator, ScopeKey scope, PermissionId permission, Instant now);
}
