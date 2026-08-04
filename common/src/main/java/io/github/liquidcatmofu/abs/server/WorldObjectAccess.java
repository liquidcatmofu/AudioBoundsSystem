package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationDecision;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.WorldObjectAccessPolicy;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import net.minecraft.server.level.ServerPlayer;

import java.time.Instant;

public final class WorldObjectAccess {
    private WorldObjectAccess() {}

    public static boolean can(ServerPlayer player,
                              WorldObjectIdentity identity,
                              SpeechPermission permission) {
        return check(player, identity, permission).allowed();
    }

    public static SpeechAuthorizationDecision check(ServerPlayer player,
                                                    WorldObjectIdentity identity,
                                                    SpeechPermission permission) {
        if (player == null) {
            return SpeechAuthorizationDecision.deny("PLAYER_REQUIRED", "Server player is required");
        }
        boolean operator = player.getServer().getPlayerList().isOp(player.getGameProfile());
        SpeechAuthorizationService authorization = SpeechAuthorizationServiceRegistry.get().orElse(null);
        if (authorization == null) {
            return operator ? SpeechAuthorizationDecision.allow()
                    : SpeechAuthorizationDecision.deny(
                    "AUTHORIZATION_SERVICE_UNAVAILABLE", "Authorization service is unavailable");
        }
        return WorldObjectAccessPolicy.check(authorization, SpeechActorRef.player(player.getUUID()),
                operator, identity, permission, Instant.now());
    }
}
