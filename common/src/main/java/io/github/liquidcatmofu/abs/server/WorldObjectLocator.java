package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.authorization.WorldObjectId;
import io.github.liquidcatmofu.abs.blockentity.OwnedWorldObject;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class WorldObjectLocator {
    private static final Map<WorldObjectId, Location> locations = new ConcurrentHashMap<>();

    private WorldObjectLocator() {}

    public static void register(ServerLevel level, BlockPos pos, OwnedWorldObject object) {
        if (level == null || pos == null || object == null
                || object.getWorldObjectIdentity() == null) return;
        locations.put(object.getWorldObjectIdentity().objectId(),
                new Location(level.dimension(), pos.immutable()));
    }

    public static Optional<OwnedWorldObject> locate(
            MinecraftServer server, WorldObjectId objectId) {
        if (server == null || objectId == null) return Optional.empty();
        Location location = locations.get(objectId);
        if (location == null) return Optional.empty();
        ServerLevel level = server.getLevel(location.dimension());
        if (level == null || !level.hasChunkAt(location.pos())) return Optional.empty();
        if (level.getBlockEntity(location.pos()) instanceof OwnedWorldObject object
                && object.getWorldObjectIdentity() != null
                && object.getWorldObjectIdentity().objectId().equals(objectId)) {
            return Optional.of(object);
        }
        locations.remove(objectId, location);
        return Optional.empty();
    }

    public static void clear() {
        locations.clear();
    }

    private record Location(ResourceKey<Level> dimension, BlockPos pos) {}
}
