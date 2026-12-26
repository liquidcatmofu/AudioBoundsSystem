package io.github.liquidcatmofu.abs.permissions;
import io.github.liquidcatmofu.abs.authorization.*;

import java.time.Instant;
/** Pure commit-time reauthorization; no store reads, external I/O or lock acquisition. */
final class ManagementAuthorization {
    private ManagementAuthorization() {}
    static void require(ManagementStateContent content, SpeechActorRef actor, boolean operator,
                        AuthorizationScope scope, SpeechPermission permission, Instant now) {
        var state = AuthorizationMappings.content(content);
        SpeechAuthorizationDecision decision = PermissionsComposition.evaluate(state, actor, operator,
                AuthorizationMappings.scope(scope), AuthorizationMappings.permission(permission), now);
        if (!decision.allowed()) throw new SecurityException(decision.code() + ": " + decision.message());
    }
}



