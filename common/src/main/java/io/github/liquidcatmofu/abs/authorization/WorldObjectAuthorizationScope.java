package io.github.liquidcatmofu.abs.authorization;

public record WorldObjectAuthorizationScope(
        WorldObjectOwner owner,
        WorldObjectId objectId
) implements AuthorizationScope {
    public WorldObjectAuthorizationScope {
        if (owner == null) throw new IllegalArgumentException("world object owner is required");
        if (objectId == null) throw new IllegalArgumentException("world object id is required");
    }
}
