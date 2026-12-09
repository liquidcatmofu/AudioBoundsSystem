package io.github.liquidcatmofu.authorization.core;

import io.github.liquidcatmofu.authorization.api.*;
import java.util.ArrayList;
import java.util.UUID;
/** State-only grant updates; host-specific grantability and audit wording remain in the host. */
public final class GrantMutations {
    private GrantMutations() {}
    public static AuthorizationContent add(AuthorizationContent state, Grant grant) {
        var grants = new ArrayList<>(state.grants());
        grants.add(grant);
        return state.withGrants(grants);
    }
    public static AuthorizationContent remove(AuthorizationContent state, UUID id, ScopeKey scope) {
        var grants = new ArrayList<>(state.grants());
        if (!grants.removeIf(value -> value.grantId().equals(id) && value.scope().equals(scope))) {
            throw new IllegalArgumentException("grant does not exist");
        }
        return state.withGrants(grants);
    }
}
