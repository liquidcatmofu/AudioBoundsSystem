package io.github.liquidcatmofu.abs.server.web;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import io.github.liquidcatmofu.abs.authorization.AuthorizationCapabilities;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

/** GET /api/me: authenticated player identity, OP state and server-authoritative capabilities. */
public class MeApiHandler implements HttpHandler {
    private static final Gson GSON = new Gson();
    private final MinecraftServer server;

    public MeApiHandler(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        Optional<UUID> session = WebAuthHelper.extractSessionToken(exchange);
        UUID playerUuid = session.flatMap(WebSessionStore::getPlayerUuid).orElse(null);
        if (playerUuid == null) {
            WebAuthHelper.sendError(exchange, 401, "Unauthorized");
            return;
        }

        ServerPlayer player = server.getPlayerList().getPlayer(playerUuid);
        String name = player != null ? player.getGameProfile().getName() : playerUuid.toString();
        boolean isOp = player != null && server.getPlayerList().isOp(player.getGameProfile());
        AuthorizationCapabilities capabilities = SpeechAuthorizationServiceRegistry.capabilities();

        JsonObject json = new JsonObject();
        json.addProperty("uuid", playerUuid.toString());
        json.addProperty("name", name);
        json.addProperty("isOp", isOp);
        json.addProperty("authorizationMode", capabilities.failed() ? "FAILED"
                : capabilities.detailedAuthorization() ? "DETAILED" : "STANDARD");
        json.addProperty("detailedAuthorization", capabilities.detailedAuthorization());
        json.addProperty("organizationManagement", capabilities.organizationManagement());
        json.addProperty("publicGrants", capabilities.publicGrants());
        json.addProperty("ownershipTransfer", capabilities.ownershipTransfer());
        json.addProperty("libraryAcl", capabilities.libraryAcl());
        json.addProperty("reviewWorkflow", capabilities.reviewWorkflow());
        json.addProperty("allowEditOthers", capabilities.allowEditOthers());
        json.addProperty("providerId", capabilities.providerId());
        capabilities.failureCode().ifPresent(value -> json.addProperty("authorizationFailureCode", value));
        capabilities.failureMessage().ifPresent(value -> json.addProperty("authorizationFailureMessage", value));
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(json));
    }
}
