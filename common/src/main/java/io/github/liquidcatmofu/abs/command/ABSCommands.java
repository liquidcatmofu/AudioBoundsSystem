package io.github.liquidcatmofu.abs.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import dev.architectury.networking.NetworkManager;
import dev.architectury.platform.Platform;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationArchiveConfirmations;
import io.github.liquidcatmofu.abs.authorization.OrganizationManagement;
import io.github.liquidcatmofu.abs.authorization.OwnershipTransferOperations;
import io.github.liquidcatmofu.abs.authorization.PublicGrantManagement;
import io.github.liquidcatmofu.abs.authorization.OrganizationRole;
import io.github.liquidcatmofu.abs.authorization.OwnershipTransferRequest;
import io.github.liquidcatmofu.abs.authorization.OwnershipTransferService;
import io.github.liquidcatmofu.abs.authorization.AuthorizationGrant;
import io.github.liquidcatmofu.abs.authorization.PublicGrantManagementService;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.blockentity.OwnedWorldObject;
import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.github.liquidcatmofu.abs.server.WorldObjectPlacementSelections;
import io.github.liquidcatmofu.abs.server.WorldObjectLocator;
import io.netty.buffer.Unpooled;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.time.Instant;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.Arrays;
import java.util.stream.Collectors;

public final class ABSCommands {
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss XXX")
            .withZone(ZoneId.systemDefault());
    private static final OrganizationArchiveConfirmations ARCHIVE_CONFIRMATIONS =
            OrganizationArchiveConfirmations.shared();

    private ABSCommands() {}

    public static void register() {
        CommandRegistrationEvent.EVENT.register((dispatcher, registryAccess, selection) ->
            dispatcher.register(
                Commands.literal("abs")
                    .then(Commands.literal("help")
                        .executes(ABSCommands::executeHelp))
                    .then(Commands.literal("guide")
                        .executes(ABSCommands::executeGuide))
                    .then(Commands.literal("ui")
                        .executes(ABSCommands::executeUi))
                    .then(authorizationCommands())
                    .then(organizationCommands())
                    .then(ownershipCommands())
            )
        );
    }

    private static int executeHelp(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        source.sendSuccess(() -> Component.literal(
                "[ABS] 基本: Speakerへ音源を設定し、Controllerのキューから再生します。"), false);
        source.sendSuccess(() -> Component.literal(
                "[ABS] WebUI: /abs ui  組織: /abs organization role list"), false);
        source.sendSuccess(() -> Component.literal(
                "[ABS] 設置帰属: /abs ownership place personal|organization|public [minutes]"), false);
        source.sendSuccess(() -> Component.literal(
                "[ABS] 移転: /abs ownership transfer help"), false);
        source.sendSuccess(() -> Component.literal(
                "[ABS] Public grant: /abs authorization public grant|list|revoke"), false);
        if (Platform.isModLoaded("guideme")) {
            sendGuideLink(source);
        } else if (Platform.isFabric()) {
            source.sendSuccess(() -> Component.literal(
                            "[ABS] GuideMEにはMinecraft 1.20.1 Fabric版がありません。詳細はForge版でGuideMEを導入するか、")
                    .append(githubDocumentationLink())
                    .append(Component.literal(" を参照してください。")), false);
        } else {
            source.sendSuccess(() -> Component.literal(
                    "[ABS] 詳細なゲーム内説明書はForge版でGuideMEを導入すると利用できます。"), false);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int executeGuide(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!Platform.isModLoaded("guideme")) {
            if (Platform.isFabric()) {
                source.sendFailure(Component.literal(
                                "[ABS] GuideMEにはMinecraft 1.20.1 Fabric版がないため、この環境では説明書を開けません。/abs help または ")
                        .append(githubDocumentationLink())
                        .append(Component.literal(" を使用してください。Forge版ではGuideMEを導入すると利用できます。")));
            } else {
                source.sendFailure(Component.literal(
                        "[ABS] GuideMEが導入されていません。Minecraft 1.20.1 Forge版GuideMEをクライアントとサーバーへ導入するか、/abs help を使用してください。"));
            }
            return 0;
        }
        sendGuideLink(source);
        return Command.SINGLE_SUCCESS;
    }

    private static void sendGuideLink(CommandSourceStack source) {
        Component open = Component.literal("[ABS説明書を開く]").setStyle(Style.EMPTY
                .withColor(0x55FFFF).withUnderlined(true)
                .withClickEvent(new ClickEvent(
                        ClickEvent.Action.RUN_COMMAND, "/guidemec abs:guide open")));
        source.sendSuccess(() -> Component.literal("[ABS] ").append(open), false);
    }

    private static Component githubDocumentationLink() {
        return Component.literal("[GitHub]").setStyle(Style.EMPTY
                .withColor(0x55FFFF).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL,
                        "https://github.com/liquidcatmofu/AudioBoundsSystem")));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack>
    authorizationCommands() {
        var player = Commands.literal("player")
                .then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("permissions", StringArgumentType.greedyString())
                                .executes(ctx -> executePublicGrantPlayer(ctx, 60))));
        var automation = publicGrantActorBranch("automation", SpeechActorType.AUTOMATION);
        var integration = publicGrantActorBranch("integration", SpeechActorType.INTEGRATION);
        var grant = Commands.literal("grant").then(player).then(automation).then(integration);
        var revoke = Commands.literal("revoke")
                .then(Commands.argument("grantId", StringArgumentType.word())
                        .suggests(ABSCommands::suggestPublicGrantIds)
                        .executes(ctx -> executePublicGrantRevoke(ctx, ""))
                        .then(Commands.argument("reason", StringArgumentType.greedyString())
                                .executes(ctx -> executePublicGrantRevoke(ctx,
                                        StringArgumentType.getString(ctx, "reason")))));
        return Commands.literal("authorization")
                .then(Commands.literal("public").then(grant)
                        .then(Commands.literal("list").executes(ABSCommands::executePublicGrantList))
                        .then(revoke));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack>
    publicGrantActorBranch(String literal, SpeechActorType type) {
        var permissions = Commands.argument("permissions", StringArgumentType.greedyString())
                .executes(ctx -> executePublicGrantActor(ctx, type, 60));
        var subject = Commands.argument("subject", StringArgumentType.word()).then(permissions);
        var provider = Commands.argument("provider", StringArgumentType.word()).then(subject);
        return Commands.literal(literal).then(provider);
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack>
    organizationCommands() {
        return Commands.literal("organization")
                .then(Commands.literal("create")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .then(Commands.argument("displayName", StringArgumentType.greedyString())
                                        .executes(ABSCommands::executeOrganizationCreate))))
                .then(Commands.literal("archive")
                        .then(Commands.literal("confirm")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .then(Commands.argument("token", StringArgumentType.word())
                                                .executes(ABSCommands::executeOrganizationArchiveConfirm))))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .then(Commands.argument("reason", StringArgumentType.greedyString())
                                        .executes(ABSCommands::executeOrganizationArchive))))
                .then(Commands.literal("member")
                        .then(Commands.literal("list")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ABSCommands::executeMembershipList)))
                        .then(Commands.literal("set")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .then(Commands.argument("player", EntityArgument.player())
                                                .then(Commands.argument("role", StringArgumentType.word())
                                                        .suggests((context, builder) ->
                                                                SharedSuggestionProvider.suggest(
                                                                        Arrays.stream(OrganizationRole.values())
                                                                                .map(Enum::name), builder))
                                                        .executes(ABSCommands::executeMembershipSet)))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .then(Commands.argument("player", EntityArgument.player())
                                                .executes(ctx -> executeMembershipRemove(ctx, ""))
                                                .then(Commands.argument("reason", StringArgumentType.greedyString())
                                                        .executes(ctx -> executeMembershipRemove(
                                                                ctx, StringArgumentType.getString(ctx, "reason")))))))
                .then(Commands.literal("role")
                        .then(Commands.literal("list")
                                .executes(ABSCommands::executeRoleList))
                        .then(Commands.literal("describe")
                                .then(Commands.argument("role", StringArgumentType.word())
                                        .suggests((context, builder) ->
                                                SharedSuggestionProvider.suggest(
                                                        Arrays.stream(OrganizationRole.values())
                                                                .map(Enum::name), builder))
                                        .executes(ABSCommands::executeRoleDescribe)))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack>
    ownershipCommands() {
        return Commands.literal("ownership")
                .then(Commands.literal("place")
                        .then(Commands.literal("personal")
                                .executes(ctx -> executePlacePersonal(ctx, 30))
                                .then(Commands.argument("minutes", IntegerArgumentType.integer(1, 1440))
                                        .executes(ctx -> executePlacePersonal(ctx,
                                                IntegerArgumentType.getInteger(ctx, "minutes")))))
                        .then(Commands.literal("organization")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> executePlaceOrganization(ctx, 30))
                                        .then(Commands.argument("minutes", IntegerArgumentType.integer(1, 1440))
                                                .executes(ctx -> executePlaceOrganization(ctx,
                                                        IntegerArgumentType.getInteger(ctx, "minutes"))))))
                        .then(Commands.literal("public")
                                .executes(ctx -> executePlacePublic(ctx, 30))
                                .then(Commands.argument("minutes", IntegerArgumentType.integer(1, 1440))
                                        .executes(ctx -> executePlacePublic(ctx,
                                                IntegerArgumentType.getInteger(ctx, "minutes"))))))
                .then(Commands.literal("transfer")
                        .then(Commands.literal("help")
                                .executes(ABSCommands::executeTransferHelp))
                        .then(Commands.literal("list")
                                .executes(ABSCommands::executeTransferList))
                        .then(Commands.literal("request")
                                .then(Commands.literal("personal")
                                        .then(Commands.argument("player", EntityArgument.player())
                                                .executes(ABSCommands::executeTransferRequestPersonal)))
                                .then(Commands.literal("organization")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .executes(ABSCommands::executeTransferRequestOrganization)))
                                .then(Commands.literal("public")
                                        .executes(ABSCommands::executeTransferRequestPublic)))
                        .then(Commands.literal("accept")
                                .then(Commands.argument("requestId", StringArgumentType.word())
                                        .suggests(ABSCommands::suggestTransferRequestIds)
                                        .executes(ABSCommands::executeTransferAccept)))
                        .then(Commands.literal("reject")
                                .then(Commands.argument("requestId", StringArgumentType.word())
                                        .suggests(ABSCommands::suggestTransferRequestIds)
                                        .executes(ctx -> executeTransferReject(ctx, ""))
                                        .then(Commands.argument("reason", StringArgumentType.greedyString())
                                                .executes(ctx -> executeTransferReject(
                                                        ctx, StringArgumentType.getString(ctx, "reason"))))))
                        .then(Commands.literal("cancel")
                                .then(Commands.argument("requestId", StringArgumentType.word())
                                        .suggests(ABSCommands::suggestTransferRequestIds)
                                        .executes(ABSCommands::executeTransferCancel)))
                        .then(Commands.literal("override")
                                .then(Commands.argument("requestId", StringArgumentType.word())
                                        .suggests(ABSCommands::suggestTransferRequestIds)
                                        .then(Commands.argument("reason", StringArgumentType.greedyString())
                                                .executes(ABSCommands::executeTransferOverride)))));
    }

    private static int executeUi(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("[ABS] プレイヤーのみ実行可能です。"));
            return 0;
        }
        NetworkManager.sendToPlayer(player, ABSNetwork.OPEN_WEB_UI,
                new FriendlyByteBuf(Unpooled.buffer()));
        source.sendSuccess(() -> Component.literal("[ABS] クライアントにダッシュボードを準備しています。"), false);

        return Command.SINGLE_SUCCESS;
    }

    private static int executeOrganizationCreate(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            OrganizationId id = organizationId(ctx);
            String name = StringArgumentType.getString(ctx, "displayName");
            management().create(actor(source), isOperator(source), id, name);
            return "[ABS] 組織 " + id + "（" + name + "）を作成しました。";
        });
    }

    private static int executePublicGrantPlayer(CommandContext<CommandSourceStack> ctx, int minutes) {
        ServerPlayer target;
        try {
            target = EntityArgument.getPlayer(ctx, "player");
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException exception) {
            return fail(ctx, exception);
        }
        return executePublicGrant(ctx, SpeechActorRef.player(target.getUUID()), minutes);
    }

    private static int executePublicGrantActor(CommandContext<CommandSourceStack> ctx,
                                               SpeechActorType type, int minutes) {
        SpeechActorRef target = new SpeechActorRef(type,
                StringArgumentType.getString(ctx, "provider"),
                StringArgumentType.getString(ctx, "subject"));
        return executePublicGrant(ctx, target, minutes);
    }

    private static int executePublicGrant(CommandContext<CommandSourceStack> ctx,
                                          SpeechActorRef target, int minutes) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            ParsedPublicGrant parsed = parsePublicGrant(
                    StringArgumentType.getString(ctx, "permissions"), minutes);
            Instant now = Instant.now();
            AuthorizationGrant grant = publicGrants().grant(actor(source), isOperator(source), target,
                    parsed.permissions(), now,
                    java.util.Optional.of(now.plusSeconds(parsed.minutes() * 60L)),
                    java.util.Optional.empty());
            return "[ABS] Public grantを作成しました。grantId=" + grant.grantId()
                    + " actor=" + target.type() + "/" + target.provider()
                    + "/" + target.subjectId() + " expires=" + DISPLAY_TIME.format(grant.expiresAt().orElseThrow());
        });
    }

    private static int executePublicGrantRevoke(CommandContext<CommandSourceStack> ctx, String reason) {
        return execute(ctx, () -> {
            UUID grantId;
            try {
                grantId = UUID.fromString(StringArgumentType.getString(ctx, "grantId"));
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("grantId はUUID形式で指定してください");
            }
            AuthorizationGrant revoked = publicGrants().revoke(actor(ctx.getSource()),
                    isOperator(ctx.getSource()), grantId, java.util.Optional.ofNullable(reason));
            return "[ABS] Public grantを取り消しました。grantId=" + revoked.grantId();
        });
    }

    private static int executePublicGrantList(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            var grants = publicGrants().list(actor(source), isOperator(source));
            source.sendSuccess(() -> Component.literal("[ABS] Public grant: " + grants.size() + "件"), false);
            for (AuthorizationGrant grant : grants) {
                String expiry = grant.expiresAt().map(DISPLAY_TIME::format).orElse("無期限");
                source.sendSuccess(() -> Component.literal(" - " + grant.grantId() + " "
                        + grant.actor().type() + "/" + grant.actor().provider() + "/"
                        + grant.actor().subjectId() + " permissions="
                        + grant.permissions().stream().map(Enum::name).sorted()
                        .collect(Collectors.joining(",")) + " expires=" + expiry), false);
            }
            return "[ABS] Public grant一覧を表示しました。";
        });
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions>
    suggestPublicGrantIds(CommandContext<CommandSourceStack> ctx,
                          com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        try {
            return SharedSuggestionProvider.suggest(
                    publicGrants().list(actor(ctx.getSource()), isOperator(ctx.getSource())).stream()
                            .map(value -> value.grantId().toString()), builder);
        } catch (RuntimeException exception) {
            return builder.buildFuture();
        }
    }

    static ParsedPublicGrant parsePublicGrant(String text, int defaultMinutes) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("permissions はカンマ区切りで指定してください");
        }
        String permissionText = text.strip();
        int minutes = defaultMinutes;
        int separator = permissionText.lastIndexOf(' ');
        if (separator >= 0) {
            String possibleMinutes = permissionText.substring(separator + 1).strip();
            if (possibleMinutes.matches("[0-9]+")) {
                try {
                    minutes = Integer.parseInt(possibleMinutes);
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException("minutes は1から10080の整数で指定してください");
                }
                permissionText = permissionText.substring(0, separator).strip();
            }
        }
        if (minutes < 1 || minutes > 10080) {
            throw new IllegalArgumentException("minutes は1から10080の範囲で指定してください");
        }
        Set<SpeechPermission> permissions = Arrays.stream(permissionText.split(","))
                .map(value -> {
                    try {
                        return SpeechPermission.valueOf(value.toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException exception) {
                        throw new IllegalArgumentException("不明な権限: " + value);
                    }
                }).collect(Collectors.toSet());
        Set<SpeechPermission> allowed = PublicGrantManagementService.publicGrantablePermissions();
        if (!allowed.containsAll(permissions)) {
            throw new IllegalArgumentException("Public grantで許可される権限: " + allowed.stream()
                    .map(Enum::name).sorted().collect(Collectors.joining(",")));
        }
        return new ParsedPublicGrant(permissions, minutes);
    }

    static record ParsedPublicGrant(Set<SpeechPermission> permissions, int minutes) {}

    private static int executeOrganizationArchive(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            if (!isOperator(source)) throw new SecurityException("operator authority is required");
            OrganizationId id = organizationId(ctx);
            String reason = StringArgumentType.getString(ctx, "reason");
            var confirmation = ARCHIVE_CONFIRMATIONS.request(
                    actor(source), id, reason, Instant.now());
            String command = "/abs organization archive confirm " + id + " "
                    + confirmation.token();
            Component confirm = Component.literal("[Confirm archive]").setStyle(Style.EMPTY
                    .withColor(0xFF5555).withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command)));
            source.sendSuccess(() -> Component.literal(
                            "[ABS] 警告: 組織 " + id
                                    + " をアーカイブすると新規設置・変更が停止します。60秒以内に ")
                    .append(confirm)
                    .append(Component.literal(" を押して確定してください。")), false);
            return "[ABS] この時点ではまだ変更されていません。reason=" + reason;
        });
    }

    private static int executeOrganizationArchiveConfirm(
            CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            if (!isOperator(source)) throw new SecurityException("operator authority is required");
            OrganizationId id = organizationId(ctx);
            UUID token;
            try {
                token = UUID.fromString(StringArgumentType.getString(ctx, "token"));
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("archive confirmation token is invalid");
            }
            var confirmation = ARCHIVE_CONFIRMATIONS.confirm(
                    actor(source), id, token, Instant.now());
            management().archive(actor(source), true, id, confirmation.reason());
            return "[ABS] 組織 " + id + " をアーカイブしました。";
        });
    }

    public static void clearTransientConfirmations() {
        ARCHIVE_CONFIRMATIONS.clear();
    }

    private static int executeMembershipSet(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            OrganizationId id = organizationId(ctx);
            ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
            OrganizationRole role = parseRole(ctx);
            management().setMembership(actor(source), isOperator(source), id,
                    target.getUUID(), Set.of(role), Instant.now());
            return "[ABS] " + target.getGameProfile().getName() + " に " + id
                    + " の " + role + " を設定しました。";
        });
    }

    private static int executeMembershipList(CommandContext<CommandSourceStack> ctx) {
        try {
            CommandSourceStack source = ctx.getSource();
            OrganizationId id = organizationId(ctx);
            var memberships = management().listMemberships(
                    actor(source), isOperator(source), id, Instant.now());
            source.sendSuccess(() -> Component.literal(
                    "[ABS] " + id + " のメンバー: " + memberships.size() + "人"), false);
            for (var membership : memberships) {
                ServerPlayer online = source.getServer().getPlayerList()
                        .getPlayer(membership.playerId());
                String player = online == null ? membership.playerId().toString()
                        : online.getGameProfile().getName() + " (" + membership.playerId() + ")";
                String roles = membership.roles().stream().map(Enum::name).sorted()
                        .collect(Collectors.joining(", "));
                source.sendSuccess(() -> Component.literal(" - " + player + ": " + roles), false);
            }
            return Command.SINGLE_SUCCESS;
        } catch (Exception exception) {
            return fail(ctx, exception);
        }
    }

    private static int executeRoleList(CommandContext<CommandSourceStack> ctx) {
        try {
            SpeechAuthorizationServiceRegistry.requireFeature("organization");
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "[ABS] ROLE: " + Arrays.stream(OrganizationRole.values())
                            .map(Enum::name).collect(Collectors.joining(", "))), false);
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "[ABS] 詳細: /abs organization role describe <ROLE>"), false);
            return Command.SINGLE_SUCCESS;
        } catch (Exception exception) {
            return fail(ctx, exception);
        }
    }

    private static int executeRoleDescribe(CommandContext<CommandSourceStack> ctx) {
        try {
            SpeechAuthorizationServiceRegistry.requireFeature("organization");
            OrganizationRole role = parseRole(ctx);
            String permissions = role.permissions().stream().map(Enum::name).sorted()
                    .collect(Collectors.joining(", "));
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "[ABS] " + role + " — " + roleSummary(role)), false);
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "[ABS] 権限: " + permissions), false);
            return Command.SINGLE_SUCCESS;
        } catch (Exception exception) {
            return fail(ctx, exception);
        }
    }

    private static int executeMembershipRemove(
            CommandContext<CommandSourceStack> ctx, String reason) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            OrganizationId id = organizationId(ctx);
            ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
            management().removeMembership(actor(source), isOperator(source), id,
                    target.getUUID(), Instant.now(), reason);
            return "[ABS] " + target.getGameProfile().getName() + " を " + id
                    + " から削除しました。";
        });
    }

    private static int executePlacePersonal(
            CommandContext<CommandSourceStack> ctx, int minutes) {
        return executeForPlayer(ctx, player -> {
            var selection = WorldObjectPlacementSelections.selectPersonal(
                    player, Instant.now(), Duration.ofMinutes(minutes));
            return placementSelectionMessage("Personal/" + player.getGameProfile().getName(),
                    minutes, selection.expiresAt());
        });
    }

    private static int executePlaceOrganization(
            CommandContext<CommandSourceStack> ctx, int minutes) {
        return executeForPlayer(ctx, player -> {
            OrganizationId id = organizationId(ctx);
            var selection = WorldObjectPlacementSelections.selectOrganization(
                    player, id, isOperator(ctx.getSource()), Instant.now(),
                    Duration.ofMinutes(minutes));
            return placementSelectionMessage("Organization/" + id, minutes,
                    selection.expiresAt());
        });
    }

    private static int executePlacePublic(
            CommandContext<CommandSourceStack> ctx, int minutes) {
        return executeForPlayer(ctx, player -> {
            var selection = WorldObjectPlacementSelections.selectPublic(
                    player, isOperator(ctx.getSource()), Instant.now(),
                    Duration.ofMinutes(minutes));
            return placementSelectionMessage("Public", minutes, selection.expiresAt());
        });
    }

    private static String placementSelectionMessage(
            String owner, int minutes, Instant expiresAt) {
        return "[ABS] ABS機器の設置帰属: " + owner + "（" + minutes
                + "分間、終了: " + DISPLAY_TIME.format(expiresAt) + "）";
    }

    private static int executeTransferRequestPersonal(CommandContext<CommandSourceStack> ctx) {
        try {
            return executeTransferRequest(ctx,
                    WorldObjectOwner.personal(EntityArgument.getPlayer(ctx, "player").getUUID()));
        } catch (Exception exception) {
            return fail(ctx, exception);
        }
    }

    private static int executeTransferRequestOrganization(CommandContext<CommandSourceStack> ctx) {
        try {
            return executeTransferRequest(ctx,
                    WorldObjectOwner.organization(organizationId(ctx)));
        } catch (Exception exception) {
            return fail(ctx, exception);
        }
    }

    private static int executeTransferRequestPublic(CommandContext<CommandSourceStack> ctx) {
        try {
            return executeTransferRequest(ctx, WorldObjectOwner.publicOwnership());
        } catch (Exception exception) {
            return fail(ctx, exception);
        }
    }

    private static int executeTransferRequest(CommandContext<CommandSourceStack> ctx,
                                              WorldObjectOwner target) throws Exception {
        CommandSourceStack source = ctx.getSource();
        OwnedTarget selected = lookedAtOwnedObject(ctx);
        OwnershipTransferRequest request = transfers().request(
                actor(source), isOperator(source), requireIdentity(selected.object()), target,
                Instant.now(), OwnershipTransferService.DEFAULT_EXPIRY);
        String requestId = request.requestId().toString();
        Component copyableId = Component.literal(requestId).setStyle(Style.EMPTY
                .withUnderlined(true).withColor(0x55FFFF)
                .withClickEvent(new ClickEvent(
                        ClickEvent.Action.COPY_TO_CLIPBOARD, requestId)));
        source.sendSuccess(() -> Component.literal(
                        "[ABS] 所有権移転を申請しました。requestId=")
                .append(copyableId)
                .append(Component.literal("（クリックでコピー・24時間有効）")), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int executeTransferAccept(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            UUID requestId = requestId(ctx);
            OwnershipTransferOperations transfers = transfers();
            OwnershipTransferRequest request = visibleTransfer(transfers, source, requestId);
            OwnedWorldObject object = locateTransferObject(source, request);
            transfers.accept(requestId, actor(source), isOperator(source), Instant.now());
            WorldObjectIdentity committed = transfers.complete(
                    requestId, actor(source), requireIdentity(object), Instant.now());
            object.reconcileCommittedOwnership(committed);
            return "[ABS] 所有権移転を承認・完了しました。requestId=" + requestId;
        });
    }

    private static int executeTransferReject(
            CommandContext<CommandSourceStack> ctx, String reason) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            UUID requestId = requestId(ctx);
            transfers().reject(requestId, actor(source), isOperator(source), Instant.now(), reason);
            return "[ABS] 所有権移転を拒否しました。requestId=" + requestId;
        });
    }

    private static int executeTransferCancel(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            UUID requestId = requestId(ctx);
            transfers().cancel(requestId, actor(source), isOperator(source), Instant.now());
            return "[ABS] 所有権移転を取り消しました。requestId=" + requestId;
        });
    }

    private static int executeTransferOverride(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            UUID requestId = requestId(ctx);
            OwnershipTransferOperations transfers = transfers();
            OwnershipTransferRequest request = visibleTransfer(transfers, source, requestId);
            OwnedWorldObject object = locateTransferObject(source, request);
            WorldObjectIdentity committed = transfers.completeWithOperatorOverride(
                    requestId, actor(source), isOperator(source), requireIdentity(object),
                    Instant.now(), StringArgumentType.getString(ctx, "reason"));
            object.reconcileCommittedOwnership(committed);
            return "[ABS] OP overrideで所有権移転を完了しました。requestId=" + requestId;
        });
    }

    private static int executeTransferList(CommandContext<CommandSourceStack> ctx) {
        try {
            CommandSourceStack source = ctx.getSource();
            var active = transfers().visibleActive(
                    actor(source), isOperator(source), Instant.now());
            source.sendSuccess(() -> Component.literal(
                    "[ABS] 関係する所有権移転リクエスト: " + active.size() + "件"), false);
            for (OwnershipTransferRequest request : active) {
                String requestId = request.requestId().toString();
                Component id = Component.literal(requestId).setStyle(Style.EMPTY
                        .withUnderlined(true).withColor(0x55FFFF)
                        .withClickEvent(new ClickEvent(
                                ClickEvent.Action.COPY_TO_CLIPBOARD, requestId)));
                Component accept = Component.literal(" [Accept]").setStyle(Style.EMPTY
                        .withColor(0x55FF55).withClickEvent(new ClickEvent(
                                ClickEvent.Action.SUGGEST_COMMAND,
                                "/abs ownership transfer accept " + requestId)));
                Component line = Component.literal(" - ")
                        .append(id)
                        .append(Component.literal(" " + request.status() + " "
                                + ownerDescriptor(request.source()) + " -> "
                                + ownerDescriptor(request.target()) + " object="
                                + request.objectId()))
                        .append(accept);
                source.sendSuccess(() -> line, false);
            }
            if (!active.isEmpty()) {
                source.sendSuccess(() -> Component.literal(
                        "[ABS] AcceptはrequestIdだけで対象を解決します。対象チャンクはロードされている必要があります。"), false);
            }
            return Command.SINGLE_SUCCESS;
        } catch (Exception exception) {
            return fail(ctx, exception);
        }
    }

    private static int executeTransferHelp(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        source.sendSuccess(() -> Component.literal(
                "[ABS] request: 見ている機器から、相手の承認を待つ移転を申請します。"), false);
        source.sendSuccess(() -> Component.literal(
                "[ABS] list: 自分が申請・承認・取消できる未完了リクエストを表示します。"), false);
        source.sendSuccess(() -> Component.literal(
                "[ABS] accept: requestIdに結び付いた機器を解決し、移転先として承認して完了します。"), false);
        source.sendSuccess(() -> Component.literal(
                "[ABS] override: OPが障害復旧時に相手の承認を省略して完了します。理由は監査へ必ず記録されます。"), false);
        return Command.SINGLE_SUCCESS;
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions>
    suggestTransferRequestIds(
            CommandContext<CommandSourceStack> ctx,
            com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        try {
            CommandSourceStack source = ctx.getSource();
            return SharedSuggestionProvider.suggest(
                    transfers().visibleActive(actor(source), isOperator(source), Instant.now())
                            .stream().map(value -> value.requestId().toString()), builder);
        } catch (RuntimeException exception) {
            return builder.buildFuture();
        }
    }

    private static OwnershipTransferRequest visibleTransfer(
            OwnershipTransferOperations transfers,
            CommandSourceStack source,
            UUID requestId) {
        return transfers.visibleActive(actor(source), isOperator(source), Instant.now()).stream()
                .filter(value -> value.requestId().equals(requestId))
                .findFirst().orElseThrow(() -> new SecurityException(
                        "このrequestIdは存在しないか、操作する権限がありません"));
    }

    private static OwnedWorldObject locateTransferObject(
            CommandSourceStack source, OwnershipTransferRequest request) {
        return WorldObjectLocator.locate(source.getServer(), request.objectId())
                .orElseThrow(() -> new IllegalStateException(
                        "対象機器がロードされていません。対象チャンクをロードしてから再実行してください"));
    }

    private static OrganizationManagement management() {
        return SpeechAuthorizationServiceRegistry.management().organizations();
    }

    private static PublicGrantManagement publicGrants() {
        return SpeechAuthorizationServiceRegistry.management().grants();
    }

    private static OwnershipTransferOperations transfers() {
        return SpeechAuthorizationServiceRegistry.management().transfers();
    }

    private static OwnedTarget lookedAtOwnedObject(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        HitResult hit = player.pick(8.0D, 1.0F, false);
        if (!(hit instanceof BlockHitResult blockHit)
                || hit.getType() != HitResult.Type.BLOCK) {
            throw new IllegalArgumentException(
                    "8ブロック以内のSpeakerまたはControllerを見ながら実行してください");
        }
        BlockPos pos = blockHit.getBlockPos();
        var blockEntity = ctx.getSource().getLevel().getBlockEntity(pos);
        if (!(blockEntity instanceof OwnedWorldObject owned)) {
            throw new IllegalArgumentException(
                    "見ているブロックは所有権対応のABS機器ではありません");
        }
        return new OwnedTarget(pos, owned);
    }

    private static String ownerDescriptor(WorldObjectOwner owner) {
        return switch (owner.kind()) {
            case PERSONAL -> "Personal/" + owner.playerId().orElseThrow();
            case ORGANIZATION -> "Organization/" + owner.organizationId().orElseThrow();
            case PUBLIC -> "Public";
        };
    }

    private record OwnedTarget(BlockPos pos, OwnedWorldObject object) {}

    private static WorldObjectIdentity requireIdentity(OwnedWorldObject object) {
        WorldObjectIdentity identity = object.getWorldObjectIdentity();
        if (identity == null) throw new IllegalStateException("ABS機器の所有権が初期化されていません");
        return identity;
    }

    private static UUID requestId(CommandContext<CommandSourceStack> ctx) {
        try {
            return UUID.fromString(StringArgumentType.getString(ctx, "requestId"));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("requestId はUUID形式で指定してください");
        }
    }

    private static OrganizationId organizationId(CommandContext<CommandSourceStack> ctx) {
        return new OrganizationId(StringArgumentType.getString(ctx, "id"));
    }

    private static SpeechActorRef actor(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        return player == null
                ? new SpeechActorRef(SpeechActorType.SYSTEM, "minecraft", "server-console")
                : SpeechActorRef.player(player.getUUID());
    }

    private static boolean isOperator(CommandSourceStack source) {
        return source.hasPermission(2);
    }

    private static int execute(CommandContext<CommandSourceStack> ctx,
                               CommandAction action) {
        try {
            String message = action.run();
            ctx.getSource().sendSuccess(() -> Component.literal(message), false);
            return Command.SINGLE_SUCCESS;
        } catch (Exception exception) {
            return fail(ctx, exception);
        }
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, Exception exception) {
        String detail = exception.getMessage() == null
                ? exception.getClass().getSimpleName() : exception.getMessage();
        Component message = Component.literal("[ABS] 操作が拒否されました: " + detail);
        ctx.getSource().sendFailure(message);
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player != null) player.displayClientMessage(message, true);
        return 0;
    }

    private static OrganizationRole parseRole(CommandContext<CommandSourceStack> ctx) {
        try {
            return OrganizationRole.valueOf(
                    StringArgumentType.getString(ctx, "role").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "role は VIEWER/EDITOR/REVIEWER/OPERATOR/BUILDER/MANAGER のいずれかです");
        }
    }

    private static String roleSummary(OrganizationRole role) {
        return switch (role) {
            case VIEWER -> "設定の閲覧と承認済み音声の利用";
            case EDITOR -> "発音辞書の編集と準備ジョブの管理";
            case REVIEWER -> "発音・音源カタログのレビュー";
            case OPERATOR -> "音声合成、機器の設定・手動再生・リンク";
            case BUILDER -> "機器の設置・設定・撤去";
            case MANAGER -> "メンバー管理と所有権移転を含む組織内の全権限";
        };
    }

    private static int executeForPlayer(CommandContext<CommandSourceStack> ctx,
                                        PlayerCommandAction action) {
        return execute(ctx, () -> {
            ServerPlayer player = ctx.getSource().getPlayer();
            if (player == null) throw new IllegalArgumentException("プレイヤーのみ実行可能です。");
            return action.run(player);
        });
    }

    @FunctionalInterface
    private interface CommandAction {
        String run() throws Exception;
    }

    @FunctionalInterface
    private interface PlayerCommandAction {
        String run(ServerPlayer player) throws Exception;
    }
}
