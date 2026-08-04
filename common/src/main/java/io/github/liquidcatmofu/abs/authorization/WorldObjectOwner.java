package io.github.liquidcatmofu.abs.authorization;

import java.util.Optional;
import java.util.UUID;

public record WorldObjectOwner(
        Kind kind,
        Optional<UUID> playerId,
        Optional<OrganizationId> organizationId
) {
    public enum Kind {
        PERSONAL,
        ORGANIZATION,
        PUBLIC
    }

    public WorldObjectOwner {
        if (kind == null) throw new IllegalArgumentException("world object owner kind is required");
        playerId = playerId == null ? Optional.empty() : playerId;
        organizationId = organizationId == null ? Optional.empty() : organizationId;
        boolean valid = switch (kind) {
            case PERSONAL -> playerId.isPresent() && organizationId.isEmpty();
            case ORGANIZATION -> playerId.isEmpty() && organizationId.isPresent();
            case PUBLIC -> playerId.isEmpty() && organizationId.isEmpty();
        };
        if (!valid) throw new IllegalArgumentException("owner identifier does not match world object owner kind");
    }

    public static WorldObjectOwner personal(UUID playerId) {
        return new WorldObjectOwner(Kind.PERSONAL, Optional.of(playerId), Optional.empty());
    }

    public static WorldObjectOwner organization(OrganizationId organizationId) {
        return new WorldObjectOwner(Kind.ORGANIZATION, Optional.empty(), Optional.of(organizationId));
    }

    public static WorldObjectOwner publicOwnership() {
        return new WorldObjectOwner(Kind.PUBLIC, Optional.empty(), Optional.empty());
    }
}
