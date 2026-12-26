package io.github.liquidcatmofu.abs.server.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import io.github.liquidcatmofu.abs.authorization.AuthorizationGrant;
import io.github.liquidcatmofu.abs.authorization.DefaultSpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.ManagementStateContent;
import io.github.liquidcatmofu.abs.authorization.ManagementStateSnapshot;
import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationArchiveConfirmations;
import io.github.liquidcatmofu.abs.authorization.OrganizationAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationManagement;
import io.github.liquidcatmofu.abs.authorization.OrganizationManagementConflict;
import io.github.liquidcatmofu.abs.authorization.OrganizationManagementService;
import io.github.liquidcatmofu.abs.authorization.OrganizationMembership;
import io.github.liquidcatmofu.abs.authorization.OrganizationRole;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.SpeechResourceAuthorization;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechScope;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Authenticated server-filtered organization and membership management API. Mutations delegate to
 * the existing organization service and atomic management-state transaction.
 */
public final class OrganizationAdminApiHandler implements HttpHandler {
    private static final Gson GSON = new GsonBuilder().create();
    private static final String ROOT = "/api/organizations";
    private static final Set<String> UNTRUSTED_KEYS = Set.of(
            "actor", "actortype", "operator", "isoperator", "isop", "op",
            "reviewer", "reviewertype", "reviewedat", "provenance", "playerid",
            "subjectid", "session", "sessiontoken", "uuid", "rolesactor");

    private final Function<UUID, Optional<Boolean>> operatorLookup;
    private final Function<UUID, Optional<UUID>> onlinePlayer;
    private final Clock clock;
    private final OrganizationManagement management;
    private final Supplier<ManagementStateSnapshot> snapshots;
    private final OrganizationArchiveConfirmations confirmations;

    public OrganizationAdminApiHandler(MinecraftServer server) {
        this(playerUuid -> {
                    ServerPlayer player = server.getPlayerList().getPlayer(playerUuid);
                    if (player == null) return Optional.empty();
                    return Optional.of(server.getPlayerList().isOp(player.getGameProfile()));
                },
                playerUuid -> {
                    ServerPlayer player = server.getPlayerList().getPlayer(playerUuid);
                    return player == null ? Optional.empty() : Optional.of(player.getUUID());
                },
                Clock.systemUTC(), defaultManagement(), ManagementState::snapshot,
                OrganizationArchiveConfirmations.shared());
    }

    OrganizationAdminApiHandler(Predicate<UUID> isOperator, Predicate<UUID> isOnline, Clock clock) {
        this(playerId -> Optional.of(isOperator.test(playerId)),
                playerId -> isOnline.test(playerId) ? Optional.of(playerId) : Optional.empty(),
                clock, defaultManagement(), ManagementState::snapshot,
                OrganizationArchiveConfirmations.shared());
    }

    OrganizationAdminApiHandler(Function<UUID, Optional<Boolean>> operatorLookup,
                                Function<UUID, Optional<UUID>> onlinePlayer,
                                Clock clock, OrganizationManagement management,
                                Supplier<ManagementStateSnapshot> snapshots,
                                OrganizationArchiveConfirmations confirmations) {
        if (operatorLookup == null || onlinePlayer == null || clock == null
                || management == null || snapshots == null || confirmations == null) {
            throw new IllegalArgumentException("organization admin dependencies are required");
        }
        this.operatorLookup = operatorLookup;
        this.onlinePlayer = onlinePlayer;
        this.clock = clock;
        this.management = management;
        this.snapshots = snapshots;
        this.confirmations = confirmations;
    }

    private static OrganizationManagement defaultManagement() {
        return new OrganizationManagementService();
    }

    private static final class UnauthorizedException extends RuntimeException {}
    private static final class NotFoundException extends RuntimeException {}

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        UUID session = WebAuthHelper.extractSessionToken(exchange).orElse(null);
        if (session == null) {
            WebAuthHelper.sendError(exchange, 401, "Unauthorized");
            return;
        }
        UUID playerId = WebSessionStore.getPlayerUuid(session).orElse(null);
        if (playerId == null) {
            WebAuthHelper.sendError(exchange, 401, "Unauthorized");
            return;
        }
        if (!WebAuthHelper.validateMutationHeader(exchange)) return;
        try {
            rejectUntrustedQuery(exchange);
            SpeechAuthorizationServiceRegistry.requireFeature("organization");
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if (path.equals(ROOT) && "GET".equals(method)) {
                listOrganizations(exchange, currentAdmin(session, playerId));
            } else if (path.equals(ROOT) && "POST".equals(method)) {
                JsonObject body = readRequestJson(exchange);
                rejectUntrustedBody(body, false);
                createOrganization(exchange, currentAdmin(session, playerId), body);
            } else if (path.equals(ROOT + "/roles") && "GET".equals(method)) {
                requireAdmin(session, playerId);
                sendRoles(exchange);
            } else if (path.equals(ROOT + "/" ) || path.equals(ROOT)) {
                WebAuthHelper.sendError(exchange, 404, "Not Found");
            } else if (path.startsWith(ROOT + "/")) {
                routeOrganization(exchange, session, playerId, method, path);
            } else {
                WebAuthHelper.sendError(exchange, 404, "Not Found");
            }
        } catch (UnauthorizedException e) {
            WebAuthHelper.sendError(exchange, 401, "Unauthorized");
        } catch (NotFoundException e) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
        } catch (RequestBodyReader.PayloadTooLargeException e) {
            WebAuthHelper.sendError(exchange, 413, "Request body too large");
        } catch (io.github.liquidcatmofu.abs.authorization.AuthorizationFeatureUnavailableException e) {
            WebAuthHelper.sendFeatureError(exchange, e);
        } catch (OrganizationManagementConflict e) {
            WebAuthHelper.sendError(exchange, 409, "Organization or membership changed");
        } catch (SecurityException e) {
            WebAuthHelper.sendError(exchange, 403, "Forbidden");
        } catch (IllegalStateException e) {
            WebAuthHelper.sendError(exchange, 409, safeMessage(e));
        } catch (IllegalArgumentException e) {
            String message = e.getMessage();
            if ("organization does not exist".equals(message)) {
                WebAuthHelper.sendError(exchange, 404, "Not Found");
            } else {
                WebAuthHelper.sendError(exchange, 400, safeMessage(e));
            }
        }
    }

    private void routeOrganization(HttpExchange exchange, UUID session, UUID playerId,
                                   String method, String path) throws IOException {
        String rest = path.substring((ROOT + "/").length());
        String[] parts = rest.split("/", -1);
        if (parts.length == 0 || parts[0].isEmpty() || parts[0].contains("?")) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        OrganizationId organizationId = parseOrganizationId(parts[0]);
        if (parts.length == 1) {
            if ("GET".equals(method)) {
                sendOrganizationDetail(exchange, currentAdmin(session, playerId), organizationId);
            } else {
                WebAuthHelper.sendError(exchange, 404, "Not Found");
            }
            return;
        }
        if (parts.length == 2 && parts[1].equals("members")) {
            if ("GET".equals(method)) {
                sendMembers(exchange, currentAdmin(session, playerId), organizationId);
            } else {
                WebAuthHelper.sendError(exchange, 404, "Not Found");
            }
            return;
        }
        if (parts.length == 2 && parts[1].equals("archive")) {
            WebAuthHelper.sendError(exchange, 404, "Not Found");
            return;
        }
        if (parts.length == 3 && parts[1].equals("archive") && parts[2].equals("request")
                && "POST".equals(method)) {
            JsonObject body = readRequestJson(exchange);
            rejectUntrustedBody(body, false);
            requestArchive(exchange, currentAdmin(session, playerId), organizationId, body);
            return;
        }
        if (parts.length == 3 && parts[1].equals("archive") && parts[2].equals("confirm")
                && "POST".equals(method)) {
            JsonObject body = readRequestJson(exchange);
            rejectUntrustedBody(body, true);
            confirmArchive(exchange, currentAdmin(session, playerId), organizationId, body);
            return;
        }
        if (parts.length == 3 && parts[1].equals("members")) {
            UUID targetPlayer = parsePlayerId(parts[2]);
            if ("PUT".equals(method) || "POST".equals(method) || "PATCH".equals(method)) {
                JsonObject body = readRequestJson(exchange);
                rejectUntrustedBody(body, false);
                setMember(exchange, currentAdmin(session, playerId), organizationId, targetPlayer, body);
                return;
            }
            if ("DELETE".equals(method)) {
                JsonObject body = readOptionalJson(exchange);
                rejectUntrustedBody(body, false);
                removeMember(exchange, currentAdmin(session, playerId), organizationId, targetPlayer, body);
                return;
            }
        }
        WebAuthHelper.sendError(exchange, 404, "Not Found");
    }

    private void listOrganizations(HttpExchange exchange, Admin admin) throws IOException {
        JsonObject response = new JsonObject();
        response.addProperty("schemaVersion", 1);
        response.addProperty("canCreate", admin.operator);
        JsonArray organizations = new JsonArray();
        admin.content().organizations().stream()
                .filter(organization -> visible(admin, organization))
                .sorted(Comparator.comparing(organization -> organization.id().value()))
                .forEach(organization -> organizations.add(organizationJson(admin, organization)));
        response.add("organizations", organizations);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private void sendOrganizationDetail(HttpExchange exchange, Admin admin, OrganizationId id) throws IOException {
        Organization organization = requireVisibleOrganization(admin, id);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(organizationJson(admin, organization)));
    }

    private void sendRoles(HttpExchange exchange) throws IOException {
        JsonObject response = new JsonObject();
        response.addProperty("schemaVersion", 1);
        JsonArray roles = new JsonArray();
        for (OrganizationRole role : OrganizationRole.values()) {
            JsonObject json = new JsonObject();
            json.addProperty("role", role.name());
            JsonArray permissions = new JsonArray();
            role.permissions().stream().map(Enum::name).sorted().forEach(permissions::add);
            json.add("permissions", permissions);
            roles.add(json);
        }
        response.add("roles", roles);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private void createOrganization(HttpExchange exchange, Admin admin, JsonObject body) throws IOException {
        String id = requiredString(body, "id");
        String displayName = requiredString(body, "displayName");
        if (!admin.operator) throw new SecurityException("operator authority is required");
        Organization created = management.create(admin.actor, true,
                new OrganizationId(id), displayName);
        Organization latest = snapshots.get().content().organizations().stream()
                .filter(organization -> organization.id().equals(created.id()))
                .findFirst().orElse(created);
        Admin current = currentAdmin(admin.session, admin.playerId);
        WebAuthHelper.sendJson(exchange, 201, GSON.toJson(organizationJson(current, latest)));
    }

    private void sendMembers(HttpExchange exchange, Admin admin, OrganizationId id) throws IOException {
        requireVisibleOrganization(admin, id);
        List<OrganizationMembership> memberships = management.listMemberships(
                admin.actor, admin.operator, id, admin.now);
        JsonObject response = new JsonObject();
        response.addProperty("schemaVersion", 1);
        response.addProperty("organizationId", id.value());
        JsonArray members = new JsonArray();
        for (OrganizationMembership membership : memberships) {
            JsonObject json = new JsonObject();
            json.addProperty("playerUuid", membership.playerId().toString());
            json.add("roles", rolesJson(membership.roles()));
            members.add(json);
        }
        response.add("members", members);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private void setMember(HttpExchange exchange, Admin admin, OrganizationId id,
                           UUID targetPlayer, JsonObject body) throws IOException {
        Organization organization = requireVisibleOrganization(admin, id);
        if (!permitted(admin, id, SpeechPermission.MEMBERSHIP_MANAGE)) {
            throw new SecurityException("membership permission is required");
        }
        if (organization.status() != OrganizationStatus.ACTIVE) {
            throw new IllegalStateException("organization is not active");
        }
        Set<OrganizationRole> roles = parseRoles(body, "roles", true);
        Set<OrganizationRole> expectedRoles = parseRoles(body, "expectedRoles", false);
        UUID confirmedTarget = requireOnlineTarget(targetPlayer);
        OrganizationMembership membership = management.setMembership(
                admin.actor, admin.operator, id, confirmedTarget, roles, expectedRoles, admin.now);
        JsonObject response = new JsonObject();
        response.addProperty("organizationId", id.value());
        response.addProperty("playerUuid", membership.playerId().toString());
        response.add("roles", rolesJson(membership.roles()));
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private void removeMember(HttpExchange exchange, Admin admin, OrganizationId id,
                              UUID targetPlayer, JsonObject body) throws IOException {
        Organization organization = requireVisibleOrganization(admin, id);
        if (!permitted(admin, id, SpeechPermission.MEMBERSHIP_MANAGE)) {
            throw new SecurityException("membership permission is required");
        }
        if (organization.status() != OrganizationStatus.ACTIVE) {
            throw new IllegalStateException("organization is not active");
        }
        String reason = body.has("reason") ? optionalString(body, "reason") : "";
        Set<OrganizationRole> expectedRoles = parseRoles(body, "expectedRoles", false);
        UUID confirmedTarget = requireOnlineTarget(targetPlayer);
        management.removeMembership(admin.actor, admin.operator, id, confirmedTarget,
                admin.now, reason, expectedRoles);
        JsonObject response = new JsonObject();
        response.addProperty("ok", true);
        response.addProperty("organizationId", id.value());
        response.addProperty("playerUuid", confirmedTarget.toString());
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private void requestArchive(HttpExchange exchange, Admin admin, OrganizationId id,
                                JsonObject body) throws IOException {
        if (!admin.operator) throw new SecurityException("operator authority is required");
        Organization organization = requireVisibleOrganization(admin, id);
        if (organization.status() != OrganizationStatus.ACTIVE) {
            throw new IllegalStateException("only active organizations can be archived");
        }
        String reason = requiredString(body, "reason");
        if (reason.isBlank()) throw new IllegalArgumentException("archive reason is required");
        var pending = confirmations.request(admin.actor, id, reason, admin.now);
        JsonObject response = new JsonObject();
        response.addProperty("organizationId", id.value());
        response.addProperty("token", pending.token().toString());
        response.addProperty("reason", pending.reason());
        response.addProperty("expiresAt", pending.expiresAt().toString());
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(response));
    }

    private void confirmArchive(HttpExchange exchange, Admin admin, OrganizationId id,
                                JsonObject body) throws IOException {
        if (!admin.operator) throw new SecurityException("operator authority is required");
        requireVisibleOrganization(admin, id);
        UUID token;
        try {
            token = UUID.fromString(requiredString(body, "token").strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("archive confirmation token is invalid");
        }
        var confirmation = confirmations.confirm(admin.actor, id, token, admin.now);
        Admin latest = currentAdmin(admin.session, admin.playerId);
        if (!latest.operator) throw new SecurityException("operator authority is required");
        Organization archived = management.archive(
                latest.actor, latest.operator, id, confirmation.reason());
        Organization current = snapshots.get().content().organizations().stream()
                .filter(organization -> organization.id().equals(id))
                .findFirst().orElse(archived);
        WebAuthHelper.sendJson(exchange, 200, GSON.toJson(organizationJson(latest, current)));
    }

    private final class Admin {
        private final UUID playerId;
        private final UUID session;
        private final SpeechActorRef actor;
        private final boolean operator;
        private final Instant now;
        private final ManagementStateSnapshot snapshot;

        private Admin(UUID playerId, UUID session, SpeechActorRef actor, boolean operator,
                      Instant now, ManagementStateSnapshot snapshot) {
            this.playerId = playerId;
            this.session = session;
            this.actor = actor;
            this.operator = operator;
            this.now = now;
            this.snapshot = snapshot;
        }

        ManagementStateContent content() { return snapshot.content(); }
    }

    private Admin currentAdmin(UUID session, UUID playerId) {
        UUID current = WebSessionStore.getPlayerUuid(session).orElse(null);
        if (current == null || !current.equals(playerId)) throw new UnauthorizedException();
        Optional<Boolean> operator = operatorLookup.apply(playerId);
        if (operator == null || operator.isEmpty()) throw new UnauthorizedException();
        return new Admin(playerId, session, SpeechActorRef.player(playerId), operator.get(),
                Instant.now(clock), snapshots.get());
    }

    private Admin requireAdmin(UUID session, UUID playerId) {
        return currentAdmin(session, playerId);
    }

    private Organization requireVisibleOrganization(Admin admin, OrganizationId id) {
        Organization organization = admin.content().organizations().stream()
                .filter(value -> value.id().equals(id)).findFirst().orElse(null);
        if (organization == null || !visible(admin, organization)) throw new NotFoundException();
        return organization;
    }

    private boolean visible(Admin admin, Organization organization) {
        if (admin.operator) return true;
        if (organization.status() == OrganizationStatus.TOMBSTONED) return false;
        boolean member = admin.content().memberships().stream()
                .anyMatch(membership -> membership.organizationId().equals(organization.id())
                        && membership.playerId().equals(admin.playerId));
        return member || activeOrganizationGrant(admin, organization.id());
    }

    private boolean activeOrganizationGrant(Admin admin, OrganizationId id) {
        for (AuthorizationGrant grant : admin.content().grants()) {
            if (!grant.actor().equals(admin.actor) || !grant.isActiveAt(admin.now)) continue;
            if (grant.scope() instanceof OrganizationAuthorizationScope scope
                    && scope.organizationId().equals(id)) return true;
            if (grant.scope() instanceof SpeechAuthorizationScope scope
                    && scope.scope().kind() == SpeechScope.Kind.ORGANIZATION
                    && scope.scope().organizationId().filter(id::equals).isPresent()) return true;
        }
        return false;
    }

    private boolean permitted(Admin admin, OrganizationId id, SpeechPermission permission) {
        return SpeechResourceAuthorization.decision(admin.content(), admin.actor, admin.operator,
                new OrganizationAuthorizationScope(id), permission, admin.now).allowed();
    }

    private JsonObject organizationJson(Admin admin, Organization organization) {
        JsonObject json = new JsonObject();
        json.addProperty("id", organization.id().value());
        json.addProperty("displayName", organization.displayName());
        json.addProperty("status", organization.status().name());
        Set<OrganizationRole> ownRoles = admin.content().memberships().stream()
                .filter(membership -> membership.organizationId().equals(organization.id())
                        && membership.playerId().equals(admin.playerId))
                .map(OrganizationMembership::roles).findFirst().orElse(Set.of());
        json.add("roles", rolesJson(ownRoles));
        boolean manage = permitted(admin, organization.id(), SpeechPermission.MEMBERSHIP_MANAGE);
        boolean active = organization.status() == OrganizationStatus.ACTIVE;
        json.addProperty("canManageMembers", manage);
        json.addProperty("canSetMembers", manage && active);
        json.addProperty("canRemoveMembers", manage && active);
        json.addProperty("canArchive", admin.operator && active);
        return json;
    }

    private UUID requireOnlineTarget(UUID requested) {
        return onlinePlayer.apply(requested)
                .orElseThrow(() -> new IllegalArgumentException("target player must be online"));
    }

    private static JsonArray rolesJson(Set<OrganizationRole> roles) {
        JsonArray array = new JsonArray();
        roles.stream().map(Enum::name).sorted().forEach(array::add);
        return array;
    }

    private static Set<OrganizationRole> parseRoles(JsonObject body, String field, boolean requireNonEmpty) {
        if (!body.has(field) || !body.get(field).isJsonArray()) {
            throw new IllegalArgumentException(field + " must be an array of roles");
        }
        EnumSet<OrganizationRole> roles = EnumSet.noneOf(OrganizationRole.class);
        for (JsonElement element : body.getAsJsonArray(field)) {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException(field + " must contain role names");
            }
            String value = element.getAsString();
            try {
                roles.add(OrganizationRole.valueOf(value));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("unknown organization role: " + value);
            }
        }
        if (requireNonEmpty && roles.isEmpty()) {
            throw new IllegalArgumentException(field + " must contain at least one role");
        }
        return Set.copyOf(roles);
    }

    private static OrganizationId parseOrganizationId(String value) {
        try {
            return new OrganizationId(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("invalid organization id");
        }
    }

    private static UUID parsePlayerId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("invalid player uuid");
        }
    }

    private static String requiredString(JsonObject body, String field) {
        if (!body.has(field) || !body.get(field).isJsonPrimitive()
                || !body.get(field).getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return body.get(field).getAsString();
    }

    private static String optionalString(JsonObject body, String field) {
        if (!body.has(field) || body.get(field).isJsonNull()) return "";
        if (!body.get(field).isJsonPrimitive() || !body.get(field).getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(field + " must be a string");
        }
        return body.get(field).getAsString();
    }

    private static JsonObject readRequestJson(HttpExchange exchange) throws IOException {
        try {
            return RequestBodyReader.readJson(exchange);
        } catch (RequestBodyReader.PayloadTooLargeException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("invalid JSON body", e);
        }
    }

    private static JsonObject readOptionalJson(HttpExchange exchange) throws IOException {
        byte[] bytes = RequestBodyReader.readBytes(exchange, RequestBodyReader.MAX_JSON_BYTES);
        String text = new String(bytes, StandardCharsets.UTF_8).strip();
        if (text.isEmpty()) return new JsonObject();
        try {
            JsonElement parsed = com.google.gson.JsonParser.parseString(text);
            if (!parsed.isJsonObject()) throw new IllegalArgumentException("JSON object body is required");
            return parsed.getAsJsonObject();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("invalid JSON body", e);
        }
    }

    private static void rejectUntrustedBody(JsonObject body, boolean allowToken) {
        for (String key : body.keySet()) {
            String normalized = key.toLowerCase(Locale.ROOT);
            if (allowToken && "token".equals(normalized)) continue;
            if (UNTRUSTED_KEYS.contains(normalized)) {
                throw new IllegalArgumentException("untrusted input field: " + key);
            }
        }
    }

    private static void rejectUntrustedQuery(HttpExchange exchange) {
        String query = exchange.getRequestURI().getRawQuery();
        if (query == null || query.isBlank()) return;
        for (String pair : query.split("&")) {
            String name = URLDecoder.decode(pair.split("=", 2)[0], StandardCharsets.UTF_8);
            if (UNTRUSTED_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("untrusted input parameter: " + name);
            }
        }
    }

    private static String safeMessage(RuntimeException failure) {
        String message = failure.getMessage();
        if (message == null || message.isBlank()) return "Organization operation failed";
        return message.length() > 200 ? "Organization operation failed" : message;
    }
}
