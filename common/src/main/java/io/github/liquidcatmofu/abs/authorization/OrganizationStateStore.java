package io.github.liquidcatmofu.abs.authorization;
import java.io.IOException;
import java.util.Map;
import java.util.function.UnaryOperator;
/** The callback runs once on the latest state, before audit/revision/persistence; throwing aborts it. */
public interface OrganizationStateStore {
    OrganizationStateSnapshot snapshot();
    OrganizationStateSnapshot transact(SpeechActorRef actor, AuthorizationScope scope, String action,
            String targetId, Map<String,String> details, UnaryOperator<OrganizationStateContent> mutation)
            throws IOException;
}
