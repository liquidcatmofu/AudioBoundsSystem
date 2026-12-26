package io.github.liquidcatmofu.abs.permissions;
import io.github.liquidcatmofu.abs.authorization.*;
import io.github.liquidcatmofu.authorization.api.*;
import java.io.IOException;
import java.util.Map;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
/** The only storage adapter. Projects the callback's latest content and merges into that same content. */
public final class ManagementStateAuthorizationAdapter implements AuthorizationStateStore {
    private final Supplier<ManagementStateSnapshot> snapshots;
    private final Transaction transactions;
    public ManagementStateAuthorizationAdapter(Supplier<ManagementStateSnapshot> snapshots, Transaction transactions) {
        this.snapshots = snapshots;
        this.transactions = transactions;
    }
    public AuthorizationState snapshot() { return AuthorizationMappings.state(snapshots.get()); }
    public AuthorizationState transact(AuditContext audit, UnaryOperator<AuthorizationContent> mutation) throws IOException {
        return AuthorizationMappings.state(transactions.transact(audit.actor(), AuthorizationMappings.scope(audit.scope()),
                audit.action(), audit.targetId(), audit.details(), latest -> {
                    AuthorizationContent replacement = mutation.apply(AuthorizationMappings.content(latest));
                    if (replacement == null) throw new IllegalArgumentException("authorization mutation returned null");
                    return new ManagementStateContent(replacement.organizations(), replacement.memberships().stream().map(AuthorizationMappings::membership).toList(),
                            replacement.grants().stream().map(AuthorizationMappings::grant).toList(), latest.ownershipTransfers(), latest.catalog(), latest.pronunciationDictionary());
                }));
    }
    @FunctionalInterface
    public interface Transaction {
        ManagementStateSnapshot transact(SpeechActorRef actor, AuthorizationScope scope, String action, String targetId,
                Map<String,String> details, UnaryOperator<ManagementStateContent> mutation) throws IOException;
    }
}




