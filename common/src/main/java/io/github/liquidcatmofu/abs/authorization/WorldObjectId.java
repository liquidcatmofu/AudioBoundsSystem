package io.github.liquidcatmofu.abs.authorization;

import java.util.UUID;

public record WorldObjectId(UUID value) {
    public WorldObjectId {
        if (value == null) throw new IllegalArgumentException("world object id is required");
    }

    public static WorldObjectId create() {
        return new WorldObjectId(UUID.randomUUID());
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
