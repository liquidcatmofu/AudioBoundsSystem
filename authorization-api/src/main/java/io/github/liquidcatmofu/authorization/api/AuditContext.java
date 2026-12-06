package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import java.util.Map;
/** Audit and mutation must be committed together by the host store. */
public record AuditContext(SpeechActorRef actor, ScopeKey scope, String action,
                           String targetId, Map<String,String> details) {
    public AuditContext { details = Map.copyOf(details); }
}
