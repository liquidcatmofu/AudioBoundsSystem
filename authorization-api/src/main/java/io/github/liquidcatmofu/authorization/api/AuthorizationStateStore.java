package io.github.liquidcatmofu.authorization.api;
import java.io.IOException;
import java.util.function.UnaryOperator;
public interface AuthorizationStateStore {
    AuthorizationState snapshot();
    /** Apply once to the latest state under the host's existing transaction. Throwing aborts audit and revision too. */
    AuthorizationState transact(AuditContext audit, UnaryOperator<AuthorizationContent> mutation) throws IOException;
}
