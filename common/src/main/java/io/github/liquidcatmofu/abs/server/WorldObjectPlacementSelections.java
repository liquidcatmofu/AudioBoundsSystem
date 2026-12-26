package io.github.liquidcatmofu.abs.server;

import io.github.liquidcatmofu.abs.authorization.OrganizationAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.authorization.SpeechAccessHandle;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationDecision;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class WorldObjectPlacementSelections {
    public static final int MAXIMUM_MANAGEMENT_CHOICES = 256;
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
        return selectTimed(player, WorldObjectOwner.personal(player.getUUID()), now, lifetime);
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
        if (!operator && !SpeechAuthorizationServiceRegistry.detailedAuthorization()) {
            SpeechAuthorizationServiceRegistry.requireFeature("organization");
        }
        validateOrganizationSelection(player, organizationId, operator, now);
        return selectTimed(player, WorldObjectOwner.organization(organizationId), now, lifetime);
    }

    public static PlacementSelection selectPublic(
            ServerPlayer player, boolean operator, Instant now) {
        return selectPublic(player, operator, now, DEFAULT_SELECTION_LIFETIME);
    }

    public static PlacementSelection selectPublic(
            ServerPlayer player, boolean operator, Instant now, Duration lifetime) {
        requireStarted();
        requirePublicPlacement(operator);
        return selectTimed(player, WorldObjectOwner.publicOwnership(), now, lifetime);
    }

    public static void selectSessionPersonal(ServerPlayer player) {
        requireStarted();
        selectSession(player, WorldObjectOwner.personal(player.getUUID()));
    }

    public static void selectSessionOrganization(
            ServerPlayer player, OrganizationId organizationId, boolean operator, Instant now) {
        requireStarted();
        if (!operator && !SpeechAuthorizationServiceRegistry.detailedAuthorization()) {
            SpeechAuthorizationServiceRegistry.requireFeature("organization");
        }
        validateOrganizationSelection(player, organizationId, operator, now);
        selectSession(player, WorldObjectOwner.organization(organizationId));
    }

    public static void selectSessionPublic(ServerPlayer player, boolean operator) {
        requireStarted();
        requirePublicPlacement(operator);
        selectSession(player, WorldObjectOwner.publicOwnership());
    }

    /**
     * Returns the current server-validated placement owner. No selection means Personal.
     * An explicitly selected scope that is now invalid returns empty and must cancel placement.
     */
    public static Optional<WorldObjectOwner> ownerForPlacement(
            ServerPlayer player, boolean operator, Instant now) {
        requireStarted();
        if (SpeechAuthorizationServiceRegistry.capabilities().failed()) {
            return Optional.empty();
        }
        Selection selection = selections.get(player.getUUID());
        if (selection == null) return Optional.of(defaultOwner(player, operator));
        if (selection.expiresAt().filter(expiresAt -> !now.isBefore(expiresAt)).isPresent()) {
            return Optional.empty();
        }
        WorldObjectOwner owner = selection.owner();
        if (owner.kind() == WorldObjectOwner.Kind.ORGANIZATION) {
            OrganizationId organizationId = owner.organizationId().orElseThrow();
            var organization = SpeechAuthorizationServiceRegistry.management().directory().organizations().stream()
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
        } else if (owner.kind() == WorldObjectOwner.Kind.PUBLIC) {
            if (WorldOwnershipConfig.publicOwnershipRequiresOperator() && !operator) {
                return Optional.empty();
            }
            if (!operator && !SpeechAuthorizationServiceRegistry.detailedAuthorization()
                    && !WorldOwnershipConfig.allowEditOthers()) {
                return Optional.empty();
            }
        }
        return Optional.of(owner);
    }

    public static void playerDisconnected(UUID playerId) {
        if (playerId != null) selections.remove(playerId);
    }

    public static List<PlacementChoice> managementChoices(
            ServerPlayer player, boolean operator, Instant now) {
        requireStarted();
        WorldObjectOwner selected = currentOwner(player, operator);
        List<PlacementChoice> choices = new ArrayList<>();
        WorldObjectOwner personal = WorldObjectOwner.personal(player.getUUID());
        choices.add(new PlacementChoice(personal, "Personal/" + player.getGameProfile().getName(),
                "自分の所有物として設置", true, personal.equals(selected)));

        var content = SpeechAuthorizationServiceRegistry.management().directory().snapshot();
        boolean detailed = SpeechAuthorizationServiceRegistry.detailedAuthorization();
        content.organizations().stream()
                .filter(organization -> operator || (detailed && (content.memberships().stream().anyMatch(membership ->
                        membership.playerId().equals(player.getUUID())
                                && membership.organizationId().equals(organization.id()))
                        || organization.status() == OrganizationStatus.ACTIVE
                        && canPlaceForOrganization(player, organization.id(), false, now))))
                .sorted(Comparator.comparing(
                        organization -> organization.displayName().toLowerCase(Locale.ROOT)))
                .limit(MAXIMUM_MANAGEMENT_CHOICES - 2L)
                .forEach(organization -> {
                    var membership = content.memberships().stream()
                            .filter(value -> value.playerId().equals(player.getUUID()))
                            .filter(value -> value.organizationId().equals(organization.id()))
                            .findFirst();
                    String roles = membership.map(value -> value.roles().stream()
                                    .sorted().collect(Collectors.joining(", ")))
                            .orElse(operator ? "OP" : "所属なし");
                    boolean selectable = organization.status() == OrganizationStatus.ACTIVE
                            && canPlaceForOrganization(player, organization.id(), operator, now);
                    String detail = "ROLE: " + roles + " / " + organization.status()
                            + (selectable ? "" : " / 設置不可");
                    WorldObjectOwner owner = WorldObjectOwner.organization(organization.id());
                    choices.add(new PlacementChoice(owner,
                            "Organization/" + organization.displayName(), detail,
                            selectable, owner.equals(selected)));
                });

        WorldObjectOwner publicOwner = WorldObjectOwner.publicOwnership();
        boolean publicSelectable = operator
                || (!WorldOwnershipConfig.publicOwnershipRequiresOperator()
                && (SpeechAuthorizationServiceRegistry.detailedAuthorization()
                || WorldOwnershipConfig.allowEditOthers()));
        choices.add(new PlacementChoice(publicOwner, "Public",
                WorldOwnershipConfig.publicOwnershipRequiresOperator()
                        ? "サーバー共有（OPのみ）" : "サーバー共有",
                publicSelectable, publicOwner.equals(selected)));
        return List.copyOf(choices);
    }

    public static PlacementChoice cycleSessionSelection(
            ServerPlayer player, boolean operator, Instant now) {
        List<PlacementChoice> choices = managementChoices(player, operator, now).stream()
                .filter(PlacementChoice::selectable).toList();
        if (choices.isEmpty()) throw new IllegalStateException("選択できる設置帰属がありません");
        WorldObjectOwner current = currentOwner(player, operator);
        int currentIndex = -1;
        for (int i = 0; i < choices.size(); i++) {
            if (choices.get(i).owner().equals(current)) {
                currentIndex = i;
                break;
            }
        }
        PlacementChoice next = choices.get((currentIndex + 1) % choices.size());
        selectSessionOwner(player, next.owner(), operator, now);
        return new PlacementChoice(next.owner(), next.displayName(), next.detail(), true, true);
    }

    public static PlacementSelectionState currentSelection(ServerPlayer player) {
        Selection selection = selections.get(player.getUUID());
        if (selection == null) {
            return new PlacementSelectionState(
                    defaultOwner(player, player.getServer().getPlayerList()
                            .isOp(player.getGameProfile())), Optional.empty());
        }
        return new PlacementSelectionState(selection.owner(), selection.expiresAt());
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

    private static boolean canPlaceForOrganization(
            ServerPlayer player, OrganizationId organizationId, boolean operator, Instant now) {
        try {
            requireOrganizationPlacement(player, organizationId, operator, now);
            return true;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static void validateOrganizationSelection(
            ServerPlayer player, OrganizationId organizationId, boolean operator, Instant now) {
        if (organizationId == null) throw new IllegalArgumentException("organization id is required");
        var organization = SpeechAuthorizationServiceRegistry.management().directory().organizations().stream()
                .filter(value -> value.id().equals(organizationId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("organization does not exist"));
        if (organization.status() != OrganizationStatus.ACTIVE) {
            throw new IllegalStateException("organization is not active");
        }
        requireOrganizationPlacement(player, organizationId, operator, now);
    }

    private static void requireStarted() {
        if (authorization == null) {
            throw new IllegalStateException("world object placement service is not started");
        }
    }

    private static PlacementSelection selectTimed(
            ServerPlayer player, WorldObjectOwner owner, Instant now, Duration lifetime) {
        if (player == null || owner == null || now == null) {
            throw new IllegalArgumentException("placement selection is incomplete");
        }
        if (lifetime == null || lifetime.isZero() || lifetime.isNegative()
                || lifetime.compareTo(MAXIMUM_SELECTION_LIFETIME) > 0) {
            throw new IllegalArgumentException("設置帰属の有効時間は1分以上24時間以内で指定してください");
        }
        PlacementSelection selection = new PlacementSelection(owner, now.plus(lifetime));
        selections.put(player.getUUID(), new Selection(
                owner, Optional.of(selection.expiresAt())));
        return selection;
    }

    private static void selectSession(ServerPlayer player, WorldObjectOwner owner) {
        if (player == null || owner == null) {
            throw new IllegalArgumentException("placement selection is incomplete");
        }
        selections.put(player.getUUID(), new Selection(owner, Optional.empty()));
    }

    private static void selectSessionOwner(
            ServerPlayer player, WorldObjectOwner owner, boolean operator, Instant now) {
        switch (owner.kind()) {
            case PERSONAL -> selectSessionPersonal(player);
            case ORGANIZATION -> selectSessionOrganization(
                    player, owner.organizationId().orElseThrow(), operator, now);
            case PUBLIC -> selectSessionPublic(player, operator);
        }
    }

    private static WorldObjectOwner currentOwner(ServerPlayer player, boolean operator) {
        Selection selection = selections.get(player.getUUID());
        return selection == null ? defaultOwner(player, operator) : selection.owner();
    }

    private static WorldObjectOwner defaultOwner(ServerPlayer player, boolean operator) {
        if (WorldOwnershipConfig.effectiveDefaultPlacementOwner(operator)
                == WorldOwnershipConfig.DefaultPlacementOwner.PUBLIC
                && (SpeechAuthorizationServiceRegistry.detailedAuthorization()
                || operator || WorldOwnershipConfig.allowEditOthers())) {
            return WorldObjectOwner.publicOwnership();
        }
        return WorldObjectOwner.personal(player.getUUID());
    }

    private static void requirePublicPlacement(boolean operator) {
        if (WorldOwnershipConfig.publicOwnershipRequiresOperator() && !operator) {
            throw new SecurityException("Public placement requires OP on this server");
        }
        if (!operator && !SpeechAuthorizationServiceRegistry.detailedAuthorization()
                && !WorldOwnershipConfig.allowEditOthers()) {
            throw new SecurityException(
                    "PUBLIC_WORLD_OBJECT_OP_ONLY: Public world object placement requires the Permissions addon or allow_edit_others");
        }
    }

    public record PlacementSelection(WorldObjectOwner owner, Instant expiresAt) {}

    public record PlacementSelectionState(
            WorldObjectOwner owner, Optional<Instant> expiresAt) {
        public PlacementSelectionState {
            if (owner == null) throw new IllegalArgumentException("placement owner is required");
            expiresAt = expiresAt == null ? Optional.empty() : expiresAt;
        }
    }

    public record PlacementChoice(
            WorldObjectOwner owner,
            String displayName,
            String detail,
            boolean selectable,
            boolean selected
    ) {}

    private record Selection(WorldObjectOwner owner, Optional<Instant> expiresAt) {
        private Selection {
            if (owner == null || expiresAt == null) {
                throw new IllegalArgumentException("placement selection is incomplete");
            }
        }
    }
}
