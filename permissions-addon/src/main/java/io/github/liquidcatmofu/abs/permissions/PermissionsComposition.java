package io.github.liquidcatmofu.abs.permissions;

import io.github.liquidcatmofu.abs.authorization.*;
import io.github.liquidcatmofu.authorization.api.*;
import io.github.liquidcatmofu.authorization.core.GrantMutations;
import io.github.liquidcatmofu.authorization.core.StandardAuthorizationService;
import io.github.liquidcatmofu.authorization.core.StandardOrganizationService;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Addon-owned factory for the detailed authorization core. */
final class PermissionsComposition {
    private PermissionsComposition() {}

    static StandardAuthorizationService engine(Supplier<AuthorizationState> state, Duration lifetime) {
        Map<String, Set<PermissionId>> roles = new HashMap<>();
        for (OrganizationRole role : OrganizationRole.values()) {
            roles.put(role.name(), role.permissions().stream()
                    .map(AuthorizationMappings::permission)
                    .collect(Collectors.toUnmodifiableSet()));
        }
        return new StandardAuthorizationService(state, roles,
                Arrays.stream(SpeechPermission.values())
                        .map(AuthorizationMappings::permission)
                        .collect(Collectors.toUnmodifiableSet()),
                new ABSAuthorizationPolicy(), lifetime);
    }

    static OrganizationOperations organizations(AuthorizationStateStore store,
                                                SpeechAuthorizationService initial) {
        return new StandardOrganizationService(engine(store::snapshot, Duration.ofSeconds(30)), store,
                AuthorizationMappings.permission(SpeechPermission.MEMBERSHIP_MANAGE),
                AuthorizationMappings.scope(GlobalAuthorizationScope.INSTANCE),
                id -> AuthorizationMappings.scope(new OrganizationAuthorizationScope(id)),
                (actor, operator, scope, permission, now) -> {
                    AuthorizationScope legacyScope = AuthorizationMappings.scope(scope);
                    SpeechAccessHandle access = operator
                            ? initial.issueOperatorHandle(actor, legacyScope, now)
                            : initial.issueHandle(actor, legacyScope, now);
                    return initial.check(access, AuthorizationMappings.permission(permission), now);
                });
    }

    static SpeechAuthorizationDecision evaluate(AuthorizationContent content, SpeechActorRef actor,
                                                boolean operator, ScopeKey scope,
                                                PermissionId permission, java.time.Instant now) {
        return engine(() -> {
            throw new IllegalStateException("pure evaluator must not read state");
        }, Duration.ofSeconds(30)).evaluate(content, actor, operator, scope, permission, now);
    }

    static AuthorizationContent addGrant(AuthorizationContent state, Grant grant) {
        return GrantMutations.add(state, grant);
    }

    static AuthorizationContent removeGrant(AuthorizationContent state, UUID id, ScopeKey scope) {
        return GrantMutations.remove(state, id, scope);
    }
}
