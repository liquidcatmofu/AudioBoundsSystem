package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import java.util.Map;
import java.util.Optional;
/** Exact identity only: no implicit containment, inheritance, or string-prefix matching. */
public record ScopeKey(String type, Map<String,String> identity, Optional<OrganizationId> organizationId) {
    public ScopeKey {
        if (type == null || type.isBlank() || identity == null || organizationId == null) {
            throw new IllegalArgumentException("scope identity is required");
        }
        identity = Map.copyOf(identity);
    }
}
