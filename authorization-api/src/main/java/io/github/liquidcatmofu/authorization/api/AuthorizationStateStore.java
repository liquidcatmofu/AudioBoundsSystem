package io.github.liquidcatmofu.authorization.api;
import java.io.IOException;
import java.util.function.UnaryOperator;
public interface AuthorizationStateStore {
    AuthorizationState snapshot();
    /**
     * Apply once to the latest content under the host's existing transaction. The callback must be pure.
     * The host validates identities, references and no-op updates, and commits content and audit in one revision.
     * Throwing or persistence failure must retain the previous committed state and publish no success audit/revision.
     */
    AuthorizationState transact(AuditContext audit, UnaryOperator<AuthorizationContent> mutation) throws IOException;
}
