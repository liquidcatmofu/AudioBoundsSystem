package io.github.liquidcatmofu.abs.authorization;

import java.util.Optional;
import java.util.UUID;

/**
 * Verified host context for a resource-scoped authorization decision. The host supplies the
 * owner/registrant it can prove from stored state; an empty owner means the player owner is
 * absent or cannot be proven, never a guessed owner.
 *
 * @param kind resource domain label (for example {@code speech_catalog}, {@code pronunciation},
 *             {@code library_folder}, {@code world_object})
 * @param resourceId stable resource identifier when available
 * @param ownerPlayerId proven player owner/registrant for existing resources
 * @param newResource true only for a new registration/creation that has no prior owner yet
 */
public record SpeechResourceDescriptor(
        String kind,
        String resourceId,
        Optional<UUID> ownerPlayerId,
        boolean newResource
) {
    public SpeechResourceDescriptor {
        kind = kind == null || kind.isBlank() ? "resource" : kind;
        resourceId = resourceId == null ? "" : resourceId;
        ownerPlayerId = ownerPlayerId == null ? Optional.empty() : ownerPlayerId;
    }

    public static SpeechResourceDescriptor newResource(String kind, String resourceId) {
        return new SpeechResourceDescriptor(kind, resourceId, Optional.empty(), true);
    }

    public static SpeechResourceDescriptor existing(String kind, String resourceId, Optional<UUID> owner) {
        return new SpeechResourceDescriptor(kind, resourceId, owner, false);
    }

    public static SpeechResourceDescriptor scopeOnly(String kind) {
        return new SpeechResourceDescriptor(kind, "", Optional.empty(), false);
    }
}
