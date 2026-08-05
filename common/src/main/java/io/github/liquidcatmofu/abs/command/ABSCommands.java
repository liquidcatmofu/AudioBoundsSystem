package io.github.liquidcatmofu.abs.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import dev.architectury.networking.NetworkManager;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationManagementService;
import io.github.liquidcatmofu.abs.authorization.OrganizationRole;
import io.github.liquidcatmofu.abs.authorization.OwnershipTransferRequest;
import io.github.liquidcatmofu.abs.authorization.OwnershipTransferService;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.blockentity.OwnedWorldObject;
import io.github.liquidcatmofu.abs.library.ABSLibrary;
import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.github.liquidcatmofu.abs.server.WorldObjectPlacementSelections;
import io.netty.buffer.Unpooled;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;

import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.Arrays;
import java.util.stream.Collectors;

public final class ABSCommands {
    private ABSCommands() {}

    public static void register() {
        CommandRegistrationEvent.EVENT.register((dispatcher, registryAccess, selection) ->
            dispatcher.register(
                Commands.literal("abs")
                    .then(Commands.literal("ui")
                        .executes(ABSCommands::executeUi))
                    .then(organizationCommands())
                    .then(ownershipCommands())
            )
        );
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack>
    organizationCommands() {
        return Commands.literal("organization")
                .then(Commands.literal("create")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .then(Commands.argument("displayName", StringArgumentType.greedyString())
                                        .executes(ABSCommands::executeOrganizationCreate))))
                .then(Commands.literal("archive")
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
                                                .then(Commands.argument("reason", StringArgumentType.greedyString())
                                                        .executes(ABSCommands::executeMembershipRemove)))))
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
                                .executes(ABSCommands::executePlacePersonal))
                        .then(Commands.literal("organization")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ABSCommands::executePlaceOrganization)))
                        .then(Commands.literal("public")
                                .executes(ABSCommands::executePlacePublic)))
                .then(Commands.literal("transfer")
                        .then(Commands.literal("request")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .then(Commands.literal("personal")
                                                .then(Commands.argument("player", EntityArgument.player())
                                                        .executes(ABSCommands::executeTransferRequestPersonal)))
                                        .then(Commands.literal("organization")
                                                .then(Commands.argument("id", StringArgumentType.word())
                                                        .executes(ABSCommands::executeTransferRequestOrganization)))
                                        .then(Commands.literal("public")
                                                .executes(ABSCommands::executeTransferRequestPublic))))
                        .then(Commands.literal("accept")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .then(Commands.argument("requestId", StringArgumentType.word())
                                                .executes(ABSCommands::executeTransferAccept))))
                        .then(Commands.literal("reject")
                                .then(Commands.argument("requestId", StringArgumentType.word())
                                        .then(Commands.argument("reason", StringArgumentType.greedyString())
                                                .executes(ABSCommands::executeTransferReject))))
                        .then(Commands.literal("cancel")
                                .then(Commands.argument("requestId", StringArgumentType.word())
                                        .executes(ABSCommands::executeTransferCancel)))
                        .then(Commands.literal("override")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .then(Commands.argument("requestId", StringArgumentType.word())
                                                .then(Commands.argument("reason", StringArgumentType.greedyString())
                                                        .executes(ABSCommands::executeTransferOverride))))));
    }

    private static int executeUi(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("[ABS] プレイヤーのみ実行可能です。"));
            return 0;
        }
        ABSLibrary.ensureRoot(player.getUUID(), player.getGameProfile().getName());
        NetworkManager.sendToPlayer(player, ABSNetwork.OPEN_WEB_UI,
                new FriendlyByteBuf(Unpooled.buffer()));
        source.sendSuccess(() -> Component.literal("[ABS] クライアントにダッシュボードを準備しています。"), false);

        return Command.SINGLE_SUCCESS;
    }

    private static int executeOrganizationCreate(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            OrganizationId id = organizationId(ctx);
            String name = StringArgumentType.getString(ctx, "displayName");
            management().create(actor(ctx.getSource()), true, id, name);
            return "[ABS] 組織 " + id + "（" + name + "）を作成しました。";
        });
    }

    private static int executeOrganizationArchive(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            OrganizationId id = organizationId(ctx);
            String reason = StringArgumentType.getString(ctx, "reason");
            management().archive(actor(ctx.getSource()), true, id, reason);
            return "[ABS] 組織 " + id + " をアーカイブしました。";
        });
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
        ctx.getSource().sendSuccess(() -> Component.literal(
                "[ABS] ROLE: " + Arrays.stream(OrganizationRole.values())
                        .map(Enum::name).collect(Collectors.joining(", "))), false);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "[ABS] 詳細: /abs organization role describe <ROLE>"), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int executeRoleDescribe(CommandContext<CommandSourceStack> ctx) {
        try {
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

    private static int executeMembershipRemove(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            OrganizationId id = organizationId(ctx);
            ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
            String reason = StringArgumentType.getString(ctx, "reason");
            management().removeMembership(actor(source), isOperator(source), id,
                    target.getUUID(), Instant.now(), reason);
            return "[ABS] " + target.getGameProfile().getName() + " を " + id
                    + " から削除しました。";
        });
    }

    private static int executePlacePersonal(CommandContext<CommandSourceStack> ctx) {
        return executeForPlayer(ctx, player -> {
            WorldObjectPlacementSelections.selectPersonal(player, Instant.now());
            return "[ABS] ABS機器の設置帰属: Personal（5分間、変更まで継続）";
        });
    }

    private static int executePlaceOrganization(CommandContext<CommandSourceStack> ctx) {
        return executeForPlayer(ctx, player -> {
            OrganizationId id = organizationId(ctx);
            WorldObjectPlacementSelections.selectOrganization(
                    player, id, isOperator(ctx.getSource()), Instant.now());
            return "[ABS] ABS機器の設置帰属: Organization/" + id
                    + "（5分間、変更まで継続）";
        });
    }

    private static int executePlacePublic(CommandContext<CommandSourceStack> ctx) {
        return executeForPlayer(ctx, player -> {
            WorldObjectPlacementSelections.selectPublic(
                    player, isOperator(ctx.getSource()), Instant.now());
            return "[ABS] ABS機器の設置帰属: Public（5分間、変更まで継続）";
        });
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
        OwnedWorldObject object = ownedObject(ctx);
        OwnershipTransferRequest request = transfers().request(
                actor(source), isOperator(source), requireIdentity(object), target,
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
            OwnedWorldObject object = ownedObject(ctx);
            UUID requestId = requestId(ctx);
            OwnershipTransferService transfers = transfers();
            transfers.accept(requestId, actor(source), isOperator(source), Instant.now());
            WorldObjectIdentity committed = transfers.complete(
                    requestId, actor(source), requireIdentity(object), Instant.now());
            object.reconcileCommittedOwnership(committed);
            return "[ABS] 所有権移転を承認・完了しました。requestId=" + requestId;
        });
    }

    private static int executeTransferReject(CommandContext<CommandSourceStack> ctx) {
        return execute(ctx, () -> {
            CommandSourceStack source = ctx.getSource();
            UUID requestId = requestId(ctx);
            transfers().reject(requestId, actor(source), isOperator(source), Instant.now(),
                    StringArgumentType.getString(ctx, "reason"));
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
            OwnedWorldObject object = ownedObject(ctx);
            UUID requestId = requestId(ctx);
            WorldObjectIdentity committed = transfers().completeWithOperatorOverride(
                    requestId, actor(source), isOperator(source), requireIdentity(object),
                    Instant.now(), StringArgumentType.getString(ctx, "reason"));
            object.reconcileCommittedOwnership(committed);
            return "[ABS] OP overrideで所有権移転を完了しました。requestId=" + requestId;
        });
    }

    private static OrganizationManagementService management() {
        return new OrganizationManagementService(SpeechAuthorizationServiceRegistry.delegating());
    }

    private static OwnershipTransferService transfers() {
        return new OwnershipTransferService(SpeechAuthorizationServiceRegistry.delegating());
    }

    private static OwnedWorldObject ownedObject(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(ctx, "pos");
        var blockEntity = ctx.getSource().getLevel().getBlockEntity(pos);
        if (!(blockEntity instanceof OwnedWorldObject owned)) {
            throw new IllegalArgumentException("指定位置に所有権対応のABS機器がありません");
        }
        return owned;
    }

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
