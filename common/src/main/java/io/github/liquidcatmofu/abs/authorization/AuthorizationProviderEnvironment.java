package io.github.liquidcatmofu.abs.authorization;

import java.io.IOException;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Host services exposed to an installed authorization provider. */
public interface AuthorizationProviderEnvironment {
    ManagementStateSnapshot snapshot();

    ManagementStateSnapshot transact(SpeechActorRef actor, AuthorizationScope scope,
                                     String action, String targetId,
                                     Map<String, String> details,
                                     UnaryOperator<ManagementStateContent> mutation) throws IOException;
}
