package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.authorization.OrganizationAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.authorization.SpeechAccessHandle;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationDecision;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class WorldObjectPlacementSelections {
    public static final Duration DEFAULT_SELECTION_LIFETIME = Duration.ofMinutes(30);
    public static final Duration MAXIMUM_SELECTION_LIFETIME = Duration.ofHours(24);

    private static final Map<UUID, Selection> selections = new ConcurrentHashMap<>();
    private static SpeechAuthorizationService authorization;

    private WorldObjectPlacementSelections() {}

    public static synchronized void start(SpeechAuthorizationService service) {
        if (service == null) throw new IllegalArgumentException("authorization service is required");
        authorization = service;
        selections.clear();
    }

    public static synchronized void stop() {
        authorization = null;
        selections.clear();
    }

    public static PlacementSelection selectPersonal(ServerPlayer player, Instant now) {
        return selectPersonal(player, now, DEFAULT_SELECTION_LIFETIME);
    }

    public static PlacementSelection selectPersonal(
            ServerPlayer player, Instant now, Duration lifetime) {
        requireStarted();
        return select(player, WorldObjectOwner.personal(player.getUUID()), now, lifetime);
    }

    public static PlacementSelection selectOrganization(
            ServerPlayer player, OrganizationId organizationId, boolean operator, Instant now) {
        return selectOrganization(player, organizationId, operator, now,
                DEFAULT_SELECTION_LIFETIME);
    }

    public static PlacementSelection selectOrganization(
            ServerPlayer player, OrganizationId organizationId,
            boolean operator, Instant now, Duration lifetime) {
        requireStarted();
        if (organizationId == null) throw new IllegalArgumentException("organization id is required");
        var organization = ManagementState.snapshot().content().organizations().stream()
                .filter(value -> value.id().equals(organizationId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("organization does not exist"));
        if (organization.status() != OrganizationStatus.ACTIVE) {
            throw new IllegalStateException("organization is not active");
        }
        requireOrganizationPlacement(player, organizationId, operator, now);
        return select(player, WorldObjectOwner.organization(organizationId), now, lifetime);
    }

    public static PlacementSelection selectPublic(
            ServerPlayer player, boolean operator, Instant now) {
        return selectPublic(player, operator, now, DEFAULT_SELECTION_LIFETIME);
    }

    public static PlacementSelection selectPublic(
            ServerPlayer player, boolean operator, Instant now, Duration lifetime) {
        requireStarted();
        if (!operator) throw new SecurityException("Public placement currently requires OP");
        return select(player, WorldObjectOwner.publicOwnership(), now, lifetime);
    }

    /**
     * Returns the current server-validated placement owner. No selection means Personal.
     * An explicitly selected scope that is now invalid returns empty and must cancel placement.
     */
    public static Optional<WorldObjectOwner> ownerForPlacement(
            ServerPlayer player, boolean operator, Instant now) {
        requireStarted();
        Selection selection = selections.get(player.getUUID());
        if (selection == null) return Optional.of(WorldObjectOwner.personal(player.getUUID()));
        if (!now.isBefore(selection.expiresAt())) return Optional.empty();
        WorldObjectOwner owner = selection.owner();
        if (owner.kind() == WorldObjectOwner.Kind.ORGANIZATION) {
            OrganizationId organizationId = owner.organizationId().orElseThrow();
            var organization = ManagementState.snapshot().content().organizations().stream()
                    .filter(value -> value.id().equals(organizationId))
                    .findFirst().orElse(null);
            if (organization == null || organization.status() != OrganizationStatus.ACTIVE) {
                return Optional.empty();
            }
            try {
                requireOrganizationPlacement(player, organizationId, operator, now);
            } catch (SecurityException exception) {
                return Optional.empty();
            }
        } else if (owner.kind() == WorldObjectOwner.Kind.PUBLIC && !operator) {
            return Optional.empty();
        }
        return Optional.of(owner);
    }

    public static void playerDisconnected(UUID playerId) {
        if (playerId != null) selections.remove(playerId);
    }

    public static void notifyPlacedAs(ServerPlayer player, WorldObjectOwner owner) {
        String display = switch (owner.kind()) {
            case PERSONAL -> "Personal/" + player.getGameProfile().getName();
            case ORGANIZATION -> "Organization/" + owner.organizationId().orElseThrow();
            case PUBLIC -> "Public";
        };
        player.displayClientMessage(Component.literal(
                "[ABS] " + display + " として設置しました。"), true);
    }

    private static void requireOrganizationPlacement(ServerPlayer player,
                                                     OrganizationId organizationId,
                                                     boolean operator,
                                                     Instant now) {
        SpeechActorRef actor = SpeechActorRef.player(player.getUUID());
        OrganizationAuthorizationScope scope = new OrganizationAuthorizationScope(organizationId);
        SpeechAccessHandle handle = operator
                ? authorization.issueOperatorHandle(actor, scope, now)
                : authorization.issueHandle(actor, scope, now);
        SpeechAuthorizationDecision decision = authorization.check(
                handle, SpeechPermission.WORLD_OBJECT_PLACE, now);
        if (!decision.allowed()) {
            throw new SecurityException(decision.code() + ": " + decision.message());
        }
    }

    private static void requireStarted() {
        if (authorization == null) {
            throw new IllegalStateException("world object placement service is not started");
        }
    }

    private static PlacementSelection select(
            ServerPlayer player, WorldObjectOwner owner, Instant now, Duration lifetime) {
        if (player == null || owner == null || now == null) {
            throw new IllegalArgumentException("placement selection is incomplete");
        }
        if (lifetime == null || lifetime.isZero() || lifetime.isNegative()
                || lifetime.compareTo(MAXIMUM_SELECTION_LIFETIME) > 0) {
            throw new IllegalArgumentException("設置帰属の有効時間は1分以上24時間以内で指定してください");
        }
        PlacementSelection selection = new PlacementSelection(owner, now.plus(lifetime));
        selections.put(player.getUUID(), new Selection(owner, selection.expiresAt()));
        return selection;
    }

    public record PlacementSelection(WorldObjectOwner owner, Instant expiresAt) {}

    private record Selection(WorldObjectOwner owner, Instant expiresAt) {
        private Selection {
            if (owner == null || expiresAt == null) {
                throw new IllegalArgumentException("placement selection is incomplete");
            }
        }
    }
}
