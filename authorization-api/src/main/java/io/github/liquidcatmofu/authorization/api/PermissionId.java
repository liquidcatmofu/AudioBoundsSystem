package io.github.liquidcatmofu.authorization.api;
/** Namespaced permission; registration never implies a grant. */
public record PermissionId(String namespace, String path) {
    public PermissionId {
        if (namespace == null || !namespace.matches("[a-z0-9_]+") || path == null
                || !path.matches("[a-z0-9_]+(?:[./-][a-z0-9_]+)*")) {
            throw new IllegalArgumentException("invalid permission identifier");
        }
    }
    public String toString() { return namespace + ":" + path; }
}
