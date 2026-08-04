package io.github.liquidcatmofu.abs.authorization;

import java.util.Optional;
import java.util.UUID;

public record StaticAudioOwnership(
        Kind kind,
        Optional<UUID> playerId,
        Optional<OrganizationId> organizationId
) {
    public enum Kind {
        PERSONAL,
        ORGANIZATION,
        PUBLIC
    }

    public StaticAudioOwnership {
        if (kind == null) throw new IllegalArgumentException("static audio owner kind is required");
        playerId = playerId == null ? Optional.empty() : playerId;
        organizationId = organizationId == null ? Optional.empty() : organizationId;
        boolean valid = switch (kind) {
            case PERSONAL -> playerId.isPresent() && organizationId.isEmpty();
            case ORGANIZATION -> playerId.isEmpty() && organizationId.isPresent();
            case PUBLIC -> playerId.isEmpty() && organizationId.isEmpty();
        };
        if (!valid) throw new IllegalArgumentException("owner identifier does not match static audio owner kind");
    }

    public static StaticAudioOwnership personal(UUID playerId) {
        return new StaticAudioOwnership(Kind.PERSONAL, Optional.of(playerId), Optional.empty());
    }

    public static StaticAudioOwnership organization(OrganizationId organizationId) {
        return new StaticAudioOwnership(Kind.ORGANIZATION, Optional.empty(), Optional.of(organizationId));
    }

    public static StaticAudioOwnership publicOwnership() {
        return new StaticAudioOwnership(Kind.PUBLIC, Optional.empty(), Optional.empty());
    }
}
