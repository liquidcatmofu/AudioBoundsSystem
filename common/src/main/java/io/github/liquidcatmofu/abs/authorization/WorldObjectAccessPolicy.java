package io.github.liquidcatmofu.abs.authorization;

import java.time.Instant;

public final class WorldObjectAccessPolicy {
    private WorldObjectAccessPolicy() {}

    public static SpeechAuthorizationDecision check(
            SpeechAuthorizationService authorization,
            SpeechActorRef actor,
            boolean operator,
            WorldObjectIdentity identity,
            SpeechPermission permission,
            Instant now
    ) {
        if (authorization == null || actor == null || permission == null || now == null) {
            throw new IllegalArgumentException("world object authorization context is required");
        }
        if (identity == null) {
            return operator ? SpeechAuthorizationDecision.allow()
                    : SpeechAuthorizationDecision.deny(
                            "WORLD_OBJECT_UNOWNED", "World object has no initialized owner");
        }
        WorldObjectAuthorizationScope scope = new WorldObjectAuthorizationScope(
                identity.owner(), identity.objectId());
        try {
            SpeechAccessHandle handle = operator
                    ? authorization.issueOperatorHandle(actor, scope, now)
                    : authorization.issueHandle(actor, scope, now);
            return authorization.check(handle, permission, now);
        } catch (SecurityException e) {
            String message = e.getMessage() == null ? "World object access was denied" : e.getMessage();
            return SpeechAuthorizationDecision.deny("WORLD_OBJECT_ACCESS_DENIED", message);
        }
    }

    public static boolean linkOwnersCompatible(WorldObjectOwner controller,
                                               WorldObjectOwner speaker) {
        if (controller == null || speaker == null) return false;
        return controller.equals(speaker) || speaker.kind() == WorldObjectOwner.Kind.PUBLIC;
    }
}
