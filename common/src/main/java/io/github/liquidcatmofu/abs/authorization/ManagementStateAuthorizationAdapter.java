package io.github.liquidcatmofu.abs.authorization;
import java.io.IOException;
import java.util.Map;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
/** ABS-only connection to the unified store. Does not cache or independently persist a projection. */
final class ManagementStateAuthorizationAdapter implements OrganizationStateStore {
    private final Supplier<ManagementStateSnapshot> snapshots;
    private final Transaction transactions;
    ManagementStateAuthorizationAdapter(Supplier<ManagementStateSnapshot> snapshots, Transaction transactions) {
        this.snapshots = snapshots;
        this.transactions = transactions;
    }
    static OrganizationStateContent project(ManagementStateContent content) {
        return new OrganizationStateContent(content.organizations(), content.memberships(), content.grants());
    }
    static OrganizationStateSnapshot project(ManagementStateSnapshot state) {
        return new OrganizationStateSnapshot(state.revision(), project(state.content()));
    }
    public OrganizationStateSnapshot snapshot() { return project(snapshots.get()); }
    public OrganizationStateSnapshot transact(SpeechActorRef actor, AuthorizationScope scope, String action,
            String targetId, Map<String,String> details, UnaryOperator<OrganizationStateContent> mutation)
            throws IOException {
        return project(transactions.transact(actor, scope, action, targetId, details, latest -> {
            OrganizationStateContent replacement = mutation.apply(project(latest));
            if (replacement == null) throw new IllegalArgumentException("authorization mutation returned null");
            return new ManagementStateContent(replacement.organizations(), replacement.memberships(),
                    replacement.grants(), latest.ownershipTransfers(), latest.catalog(), latest.pronunciationDictionary());
        }));
    }
    @FunctionalInterface
    interface Transaction {
        ManagementStateSnapshot transact(SpeechActorRef actor, AuthorizationScope scope, String action,
                String targetId, Map<String,String> details, UnaryOperator<ManagementStateContent> mutation)
                throws IOException;
    }
}
