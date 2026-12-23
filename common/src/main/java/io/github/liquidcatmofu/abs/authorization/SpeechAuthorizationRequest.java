package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;
import java.util.Objects;

/** Complete authorization input: authenticated actor, scope, operation, time and resource context. */
public record SpeechAuthorizationRequest(
        SpeechActorRef actor,
        boolean operator,
        AuthorizationScope scope,
        SpeechPermission permission,
        Instant now,
        SpeechResourceDescriptor resource
) {
    public SpeechAuthorizationRequest {
        if (actor == null || scope == null || now == null) {
            throw new IllegalArgumentException("authorization actor, scope and time are required");
        }
        if (resource == null) resource = SpeechResourceDescriptor.scopeOnly("scope");
    }

    public SpeechAuthorizationRequest(SpeechActorRef actor, boolean operator,
                                      AuthorizationScope scope, SpeechPermission permission,
                                      Instant now) {
        this(actor, operator, scope, permission, now, null);
    }

    public SpeechResourceDescriptor resourceOrScope() {
        return Objects.requireNonNullElseGet(resource, () -> SpeechResourceDescriptor.scopeOnly("scope"));
    }
}
