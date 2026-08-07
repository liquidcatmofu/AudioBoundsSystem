package io.github.liquidcatmofu.abs.authorization;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** OP-controlled, audited grants for actors operating in the Public speech scope. */
public final class PublicGrantManagementService {
    private static final Set<SpeechPermission> PUBLIC_GRANTABLE = Set.of(
            SpeechPermission.SPEECH_VIEW,
            SpeechPermission.SPEECH_RESOLVE_APPROVED,
            SpeechPermission.SPEECH_SYNTHESIZE,
            SpeechPermission.PRONUNCIATION_EDIT,
            SpeechPermission.PRONUNCIATION_REVIEW,
            SpeechPermission.CATALOG_REVIEW,
            SpeechPermission.PREPARATION_JOB_MANAGE,
            SpeechPermission.PRODUCTION_PACK_MANAGE);

    private final Supplier<ManagementStateSnapshot> stateSupplier;
    private final Transaction transaction;

    public PublicGrantManagementService() {
        this(ManagementState::snapshot, ManagementState::transact);
    }

    PublicGrantManagementService(Supplier<ManagementStateSnapshot> stateSupplier,
                                 Transaction transaction) {
        if (stateSupplier == null || transaction == null) {
            throw new IllegalArgumentException("public grant management dependencies are required");
        }
        this.stateSupplier = stateSupplier;
        this.transaction = transaction;
    }

    public AuthorizationGrant grant(SpeechActorRef operator,
                                    boolean operatorAuthority,
                                    SpeechActorRef subject,
                                    Set<SpeechPermission> permissions,
                                    Instant now,
                                    Optional<Instant> expiresAt,
                                    Optional<String> reason) throws IOException {
        requireOperator(operatorAuthority);
        if (operator == null || subject == null) throw new IllegalArgumentException("actors are required");
        if (subject.type() == SpeechActorType.ANONYMOUS || subject.type() == SpeechActorType.SYSTEM) {
            throw new IllegalArgumentException("anonymous and system actors cannot receive Public grants");
        }
        if (now == null) throw new IllegalArgumentException("grant creation time is required");
        Set<SpeechPermission> accepted = validatePermissions(permissions);
        Optional<Instant> expiry = expiresAt == null ? Optional.empty() : expiresAt;
        AuthorizationGrant grant = new AuthorizationGrant(UUID.randomUUID(), subject,
                publicScope(), accepted, now, expiry);
        Map<String, String> details = new java.util.LinkedHashMap<>();
        details.put("actorType", subject.type().name());
        details.put("provider", subject.provider());
        details.put("subjectId", subject.subjectId());
        details.put("permissions", accepted.stream().map(Enum::name).sorted()
                .collect(java.util.stream.Collectors.joining(",")));
        reason.filter(value -> !value.isBlank()).ifPresent(value -> details.put("reason", value.strip()));
        transaction.transact(operator, GlobalAuthorizationScope.INSTANCE,
                "public.grant.created", grant.grantId().toString(), details,
                content -> addGrant(content, grant));
        return grant;
    }

    public AuthorizationGrant revoke(SpeechActorRef operator,
                                     boolean operatorAuthority,
                                     UUID grantId,
                                     Optional<String> reason) throws IOException {
        requireOperator(operatorAuthority);
        if (operator == null || grantId == null) throw new IllegalArgumentException("operator and grant id are required");
        AuthorizationGrant existing = stateSupplier.get().content().grants().stream()
                .filter(value -> value.grantId().equals(grantId) && value.scope().equals(publicScope()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Public grant does not exist"));
        Map<String, String> details = new java.util.LinkedHashMap<>();
        details.put("actorType", existing.actor().type().name());
        details.put("provider", existing.actor().provider());
        details.put("subjectId", existing.actor().subjectId());
        reason.filter(value -> !value.isBlank()).ifPresent(value -> details.put("reason", value.strip()));
        transaction.transact(operator, GlobalAuthorizationScope.INSTANCE,
                "public.grant.revoked", grantId.toString(), details,
                content -> removeGrant(content, grantId));
        return existing;
    }

    public List<AuthorizationGrant> list(SpeechActorRef operator, boolean operatorAuthority) {
        requireOperator(operatorAuthority);
        if (operator == null) throw new IllegalArgumentException("operator is required");
        return stateSupplier.get().content().grants().stream()
                .filter(value -> value.scope().equals(publicScope()))
                .sorted(java.util.Comparator.comparing(AuthorizationGrant::createdAt)
                        .thenComparing(value -> value.grantId().toString()))
                .toList();
    }

    public static Set<SpeechPermission> publicGrantablePermissions() {
        return PUBLIC_GRANTABLE;
    }

    private static Set<SpeechPermission> validatePermissions(Set<SpeechPermission> permissions) {
        if (permissions == null || permissions.isEmpty()) {
            throw new IllegalArgumentException("at least one Public permission is required");
        }
        EnumSet<SpeechPermission> accepted = EnumSet.copyOf(permissions);
        if (!PUBLIC_GRANTABLE.containsAll(accepted)) {
            EnumSet<SpeechPermission> forbidden = EnumSet.copyOf(accepted);
            forbidden.removeAll(PUBLIC_GRANTABLE);
            throw new IllegalArgumentException("permission is not grantable in Public scope: " + forbidden);
        }
        return Set.copyOf(accepted);
    }

    private static SpeechAuthorizationScope publicScope() {
        return new SpeechAuthorizationScope(SpeechScope.publicScope());
    }

    private static ManagementStateContent addGrant(ManagementStateContent content,
                                                   AuthorizationGrant grant) {
        List<AuthorizationGrant> grants = new ArrayList<>(content.grants());
        grants.add(grant);
        return copy(content, grants);
    }

    private static ManagementStateContent removeGrant(ManagementStateContent content, UUID grantId) {
        List<AuthorizationGrant> grants = new ArrayList<>(content.grants());
        boolean removed = grants.removeIf(value -> value.grantId().equals(grantId));
        if (!removed) throw new IllegalArgumentException("Public grant does not exist");
        return copy(content, grants);
    }

    private static ManagementStateContent copy(ManagementStateContent content,
                                               List<AuthorizationGrant> grants) {
        return new ManagementStateContent(content.organizations(), content.memberships(), grants,
                content.ownershipTransfers(), content.catalog(), content.pronunciationDictionary());
    }

    private static void requireOperator(boolean operatorAuthority) {
        if (!operatorAuthority) throw new SecurityException("operator authority is required");
    }

    @FunctionalInterface
    interface Transaction {
        ManagementStateSnapshot transact(
                SpeechActorRef actor,
                AuthorizationScope scope,
                String action,
                String targetId,
                Map<String, String> details,
                UnaryOperator<ManagementStateContent> mutation
        ) throws IOException;
    }
}
