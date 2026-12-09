package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationDecision;
import java.time.Instant;
public interface AuthorizationService {
    AccessHandle issueHandle(SpeechActorRef actor, ScopeKey scope, Instant now);
    SpeechAuthorizationDecision check(AccessHandle access, PermissionId permission, Instant now);
    SpeechActorRef actor(AccessHandle access, Instant now);
    ScopeKey scope(AccessHandle access, Instant now);
}
