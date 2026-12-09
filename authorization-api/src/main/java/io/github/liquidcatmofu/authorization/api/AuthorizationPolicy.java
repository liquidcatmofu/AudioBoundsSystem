package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationDecision;
/** Host-owned resource policy. Implementations must be pure, bounded and perform no I/O. */
public interface AuthorizationPolicy {
    boolean supports(ScopeKey scope);
    boolean allowedWhenArchived(PermissionId permission);
    /** Return null to defer to role and direct-grant evaluation; explicit denial takes precedence. */
    SpeechAuthorizationDecision resourceDecision(SpeechActorRef actor, ScopeKey scope, PermissionId permission);
}
