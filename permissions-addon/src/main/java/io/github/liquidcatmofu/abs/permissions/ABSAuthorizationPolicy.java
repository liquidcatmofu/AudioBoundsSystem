package io.github.liquidcatmofu.abs.permissions;
import io.github.liquidcatmofu.abs.authorization.*;

import io.github.liquidcatmofu.authorization.api.*;
import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import java.util.UUID;
/** ABS-only resource policy. Organization role/grant evaluation lives exclusively in core. */
final class ABSAuthorizationPolicy implements AuthorizationPolicy {
    public boolean supports(ScopeKey scope) {
        try { AuthorizationMappings.scope(scope); return true; } catch (RuntimeException invalid) { return false; }
    }
    public boolean allowedWhenArchived(PermissionId permission) {
        return allowedWhenArchived(AuthorizationMappings.permission(permission));
    }
    public SpeechAuthorizationDecision resourceDecision(SpeechActorRef actor, ScopeKey key, PermissionId id) {
        AuthorizationScope scope = AuthorizationMappings.scope(key);
        SpeechPermission permission = AuthorizationMappings.permission(id);
        if (publicWorldObjectIsOperatorOnly(scope, permission)) return SpeechAuthorizationDecision.deny(
                "PUBLIC_WORLD_OBJECT_OP_ONLY", "Public world object operations require an operator on this server");
        if (publicSpeechAllows(scope, permission) || publicWorldObjectAllows(actor, scope, permission)
                || personalOwnerAllows(actor, scope, permission)) return SpeechAuthorizationDecision.allow();
        return null;
    }
    private static boolean publicSpeechAllows(AuthorizationScope scope, SpeechPermission permission) {
        return scope instanceof SpeechAuthorizationScope speech
                && speech.scope().kind() == SpeechScope.Kind.PUBLIC
                && (permission == SpeechPermission.SPEECH_VIEW
                || permission == SpeechPermission.SPEECH_RESOLVE_APPROVED);
    }

    private static boolean personalOwnerAllows(SpeechActorRef actor, AuthorizationScope scope, SpeechPermission permission) {
        if (actor.type() != SpeechActorType.PLAYER) return false;
        UUID actorId;
        try {
            actorId = UUID.fromString(actor.subjectId());
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (scope instanceof WorldObjectAuthorizationScope object) {
            return object.owner().kind() == WorldObjectOwner.Kind.PERSONAL
                    && object.owner().playerId().filter(actorId::equals).isPresent()
                    && permission.name().startsWith("WORLD_OBJECT_");
        }
        if (scope instanceof StaticAudioAuthorizationScope audio) {
            return audio.ownership().kind() == StaticAudioOwnership.Kind.PERSONAL
                    && audio.ownership().playerId().filter(actorId::equals).isPresent()
                    && permission == SpeechPermission.SPEECH_VIEW;
        }
        return false;
    }

    private static boolean publicWorldObjectAllows(
            SpeechActorRef actor, AuthorizationScope scope, SpeechPermission permission) {
        return !WorldOwnershipConfig.publicOwnershipRequiresOperator()
                && actor.type() == SpeechActorType.PLAYER
                && scope instanceof WorldObjectAuthorizationScope object
                && object.owner().kind() == WorldObjectOwner.Kind.PUBLIC
                && permission.name().startsWith("WORLD_OBJECT_");
    }

    private static boolean publicWorldObjectIsOperatorOnly(
            AuthorizationScope scope, SpeechPermission permission) {
        return WorldOwnershipConfig.publicOwnershipRequiresOperator()
                && scope instanceof WorldObjectAuthorizationScope object
                && object.owner().kind() == WorldObjectOwner.Kind.PUBLIC
                && permission.name().startsWith("WORLD_OBJECT_");
    }


    private static boolean allowedWhenArchived(SpeechPermission permission) {
        return permission == SpeechPermission.SPEECH_VIEW
                || permission == SpeechPermission.SPEECH_RESOLVE_APPROVED
                || permission == SpeechPermission.WORLD_OBJECT_VIEW
                || permission == SpeechPermission.WORLD_OBJECT_TRIGGER;
    }
}



