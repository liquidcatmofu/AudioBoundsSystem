package io.github.liquidcatmofu.abs.network;

import dev.architectury.networking.NetworkManager;
import io.github.liquidcatmofu.abs.blockentity.AudioControllerBlockEntity;
import io.github.liquidcatmofu.abs.blockentity.OwnedWorldObject;
import io.github.liquidcatmofu.abs.blockentity.SpeakerBlockEntity;
import io.github.liquidcatmofu.abs.authorization.OwnershipTransferOperations;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OwnershipTransferService;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.authorization.WorldObjectAccessPolicy;
import io.github.liquidcatmofu.abs.client.ClientPacketHandler;
import io.github.liquidcatmofu.abs.client.AudioBoundsSystemClient;
import io.github.liquidcatmofu.abs.client.LibraryEntryInfo;
import io.github.liquidcatmofu.abs.client.LibraryFolderInfo;
import io.github.liquidcatmofu.abs.client.PlacementManagementOption;
import io.github.liquidcatmofu.abs.client.PlacementManagementState;
import io.github.liquidcatmofu.abs.client.WorldObjectAccessInfo;
import io.github.liquidcatmofu.abs.client.WorldObjectTransferInfo;
import io.github.liquidcatmofu.abs.client.audio.SpeakerAudioManager;
import io.github.liquidcatmofu.abs.client.web.WebRpcClient;
import io.github.liquidcatmofu.abs.client.web.ClientWebServer;
import io.github.liquidcatmofu.abs.config.AudioControllerTomlConfig;
import io.github.liquidcatmofu.abs.config.SpeakerTomlConfig;
import io.github.liquidcatmofu.abs.data.AudioBounds;
import io.github.liquidcatmofu.abs.data.BoundsShape;
import io.github.liquidcatmofu.abs.data.ControllerRetriggerMode;
import io.github.liquidcatmofu.abs.data.FalloffCurve;
import io.github.liquidcatmofu.abs.data.RedstoneMode;
import io.github.liquidcatmofu.abs.library.ABSLibrary;
import io.github.liquidcatmofu.abs.library.AudioEntry;
import io.github.liquidcatmofu.abs.library.LibraryAudio;
import io.github.liquidcatmofu.abs.library.LibraryFolder;
import io.github.liquidcatmofu.abs.library.LibraryAccess;
import io.github.liquidcatmofu.abs.library.LibraryRef;
import io.github.liquidcatmofu.abs.library.LibrarySequence;
import io.github.liquidcatmofu.abs.library.LibraryTts;
import io.github.liquidcatmofu.abs.library.SequenceEntry;
import io.github.liquidcatmofu.abs.library.TtsEntry;
import io.github.liquidcatmofu.abs.server.AudioTransferService;
import io.github.liquidcatmofu.abs.server.WorldObjectAccess;
import io.github.liquidcatmofu.abs.server.WorldObjectPlacementSelections;
import io.github.liquidcatmofu.abs.server.web.WebRpcService;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public final class ABSNetwork {
    public static final ResourceLocation PLAYBACK_HELLO = new ResourceLocation("abs", "playback_hello");
    public static final ResourceLocation PLAYBACK_SCOPE = new ResourceLocation("abs", "playback_scope");
    public static final ResourceLocation PLAYBACK_READY = new ResourceLocation("abs", "playback_ready");
    public static final ResourceLocation PLAY_AUDIO_V2 = new ResourceLocation("abs", "play_audio_v2");
    public static final ResourceLocation STOP_AUDIO_V2 = new ResourceLocation("abs", "stop_audio_v2");
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss XXX")
            .withZone(ZoneId.systemDefault());
    private static final int MAX_CONTROLLER_TARGETS = 256;
    private static final int MAX_CONTROLLER_QUEUES = 15;
    private static final int MAX_QUEUE_ENTRIES = 256;
    private static final double MAX_CONFIG_DISTANCE_SQR = 64.0;
    public static final ResourceLocation PLAY_AUDIO = new ResourceLocation("abs", "play_audio");
    public static final ResourceLocation STOP_AUDIO = new ResourceLocation("abs", "stop_audio");
    public static final ResourceLocation REQUEST_AUDIO_TRANSFER = new ResourceLocation("abs", "request_audio_transfer");
    public static final ResourceLocation DISCARD_AUDIO_TRANSFER = new ResourceLocation("abs", "discard_audio_transfer");
    public static final ResourceLocation AUDIO_TRANSFER_CHUNK = new ResourceLocation("abs", "audio_transfer_chunk");
    public static final ResourceLocation AUDIO_TRANSFER_ERROR = new ResourceLocation("abs", "audio_transfer_error");
    public static final ResourceLocation WEB_RPC_REQUEST_START = new ResourceLocation("abs", "web_rpc_request_start");
    public static final ResourceLocation WEB_RPC_REQUEST_CHUNK = new ResourceLocation("abs", "web_rpc_request_chunk");
    public static final ResourceLocation WEB_RPC_RESPONSE_START = new ResourceLocation("abs", "web_rpc_response_start");
    public static final ResourceLocation WEB_RPC_RESPONSE_CHUNK = new ResourceLocation("abs", "web_rpc_response_chunk");
    public static final ResourceLocation OPEN_WEB_UI = new ResourceLocation("abs", "open_web_ui");
    public static final ResourceLocation SAVE_SPEAKER_CONFIG = new ResourceLocation("abs", "save_speaker_config");
    public static final ResourceLocation SAVE_AUDIO_CONTROLLER_CONFIG =
            new ResourceLocation("abs", "save_audio_controller_config");
    public static final ResourceLocation TEST_AUDIO_CONTROLLER_SIGNAL =
            new ResourceLocation("abs", "test_audio_controller_signal");
    public static final ResourceLocation STOP_AUDIO_CONTROLLER_PLAYBACK =
            new ResourceLocation("abs", "stop_audio_controller_playback");
    public static final ResourceLocation REQUEST_WORLD_OBJECT_ACCESS =
            new ResourceLocation("abs", "request_world_object_access");
    public static final ResourceLocation WORLD_OBJECT_ACCESS_RESPONSE =
            new ResourceLocation("abs", "world_object_access_response");
    public static final ResourceLocation WORLD_OBJECT_OPERATION_RESULT =
            new ResourceLocation("abs", "world_object_operation_result");
    public static final ResourceLocation WORLD_OBJECT_TRANSFER_OPERATION =
            new ResourceLocation("abs", "world_object_transfer_operation");
    public static final ResourceLocation OWNERSHIP_MANAGEMENT_STATE =
            new ResourceLocation("abs", "ownership_management_state");
    public static final ResourceLocation OWNERSHIP_MANAGEMENT_SELECT =
            new ResourceLocation("abs", "ownership_management_select");

    // ライブラリブラウザ用パケット
    public static final ResourceLocation REQUEST_LIBRARY_FOLDERS  = new ResourceLocation("abs", "req_lib_folders");
    public static final ResourceLocation LIBRARY_FOLDERS_RESPONSE = new ResourceLocation("abs", "lib_folders_resp");
    public static final ResourceLocation REQUEST_FOLDER_CONTENTS  = new ResourceLocation("abs", "req_folder_contents");
    public static final ResourceLocation FOLDER_CONTENTS_RESPONSE = new ResourceLocation("abs", "folder_contents_resp");

    private ABSNetwork() {}

    public static void registerServerHandlers() {
        NetworkManager.registerReceiver(NetworkManager.Side.C2S, PLAYBACK_HELLO, (buf, ctx) -> {
            if (buf.isReadable()) return;
            ctx.queue(() -> {
                if (ctx.getPlayer() instanceof ServerPlayer player) {
                    io.github.liquidcatmofu.abs.server.SpeakerPlaybackDelivery.hello(player);
                }
            });
        });
        NetworkManager.registerReceiver(NetworkManager.Side.C2S, PLAYBACK_READY, (buf, ctx) -> {
            PlaybackScope scope = PlaybackScope.read(buf);
            if (buf.isReadable()) return;
            ctx.queue(() -> {
                if (ctx.getPlayer() instanceof ServerPlayer player) {
                    io.github.liquidcatmofu.abs.server.SpeakerPlaybackDelivery.ready(player, scope);
                }
            });
        });
        NetworkManager.registerReceiver(NetworkManager.Side.C2S, REQUEST_WORLD_OBJECT_ACCESS,
                (buf, ctx) -> {
                    BlockPos pos = buf.readBlockPos();
                    ctx.queue(() -> {
                        if (ctx.getPlayer() instanceof ServerPlayer player) {
                            sendWorldObjectAccess(player, pos);
                        }
                    });
                });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, WORLD_OBJECT_TRANSFER_OPERATION,
                (buf, ctx) -> {
                    BlockPos pos = buf.readBlockPos();
                    String action = buf.readUtf(16);
                    String value1 = buf.readUtf(128);
                    String value2 = buf.readUtf(128);
                    ctx.queue(() -> {
                        if (ctx.getPlayer() instanceof ServerPlayer player) {
                            handleWorldObjectTransfer(player, pos, action, value1, value2);
                        }
                    });
                });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, OWNERSHIP_MANAGEMENT_SELECT,
                (buf, ctx) -> {
                    String kind = buf.readUtf(16);
                    String identity = buf.readUtf(128);
                    ctx.queue(() -> {
                        if (!(ctx.getPlayer() instanceof ServerPlayer player)) return;
                        boolean operator = player.getServer().getPlayerList()
                                .isOp(player.getGameProfile());
                        try {
                            switch (kind.toUpperCase(java.util.Locale.ROOT)) {
                                case "PERSONAL" -> WorldObjectPlacementSelections
                                        .selectSessionPersonal(player);
                                case "ORGANIZATION" -> WorldObjectPlacementSelections
                                        .selectSessionOrganization(player,
                                                new OrganizationId(identity), operator, Instant.now());
                                case "PUBLIC" -> WorldObjectPlacementSelections
                                        .selectSessionPublic(player, operator);
                                default -> throw new IllegalArgumentException("設置帰属の種類が不正です");
                            }
                            openOwnershipManagement(player, true, true,
                                    "設置帰属を変更しました。");
                        } catch (RuntimeException exception) {
                            String detail = exception.getMessage() == null
                                    ? exception.getClass().getSimpleName() : exception.getMessage();
                            openOwnershipManagement(player, true, false,
                                    "設置帰属を変更できません: " + detail);
                        }
                    });
                });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, WEB_RPC_REQUEST_START, (buf, ctx) -> {
            UUID requestId = buf.readUUID();
            String method = buf.readUtf(8);
            String path = buf.readUtf(1024);
            String contentType = buf.readUtf(128);
            String filename = buf.readUtf(1024);
            boolean csrfHeader = buf.readBoolean();
            int totalLength = buf.readVarInt();
            byte[] digest = buf.readByteArray(WebRpcProtocol.DIGEST_BYTES);
            ctx.queue(() -> {
                if (ctx.getPlayer() instanceof ServerPlayer player) {
                    WebRpcService.startRequest(player, requestId, method, path, contentType,
                            filename, csrfHeader, totalLength, digest);
                }
            });
        });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, WEB_RPC_REQUEST_CHUNK, (buf, ctx) -> {
            UUID requestId = buf.readUUID();
            int totalLength = buf.readVarInt();
            int offset = buf.readVarInt();
            byte[] chunk = buf.readByteArray(WebRpcProtocol.MAX_CHUNK_BYTES);
            ctx.queue(() -> {
                if (ctx.getPlayer() instanceof ServerPlayer player) {
                    WebRpcService.acceptChunk(player, requestId, totalLength, offset, chunk);
                }
            });
        });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, REQUEST_AUDIO_TRANSFER, (buf, ctx) -> {
            AudioTransferRequestPacket packet = AudioTransferRequestPacket.read(buf);
            ctx.queue(() -> {
                if (ctx.getPlayer() instanceof ServerPlayer player) {
                    AudioTransferService.request(player, packet.token());
                }
            });
        });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, DISCARD_AUDIO_TRANSFER, (buf, ctx) -> {
            AudioTransferRequestPacket packet = AudioTransferRequestPacket.read(buf);
            ctx.queue(() -> {
                if (ctx.getPlayer() instanceof ServerPlayer player) {
                    AudioTransferService.discard(packet.token(), player.getUUID());
                }
            });
        });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, SAVE_SPEAKER_CONFIG, (buf, ctx) -> {
            BlockPos pos = buf.readBlockPos();
            BoundsShape shape = buf.readEnum(BoundsShape.class);
            double radius = buf.readDouble();
            double width = buf.readDouble();
            double depth = buf.readDouble();
            double height = buf.readDouble();
            FalloffCurve curve = buf.readEnum(FalloffCurve.class);
            RedstoneMode redstoneMode = buf.readEnum(RedstoneMode.class);
            String audioFile = buf.readUtf(256);
            boolean subtitleEnabled = buf.readBoolean();
            String trackTitle = buf.readUtf(128);
            String subtitle = buf.readUtf(512);
            String displayName = buf.readUtf(128);

            ctx.queue(() -> {
                Player player = ctx.getPlayer();
                if (player == null || player.level() == null) return;

                BlockEntity blockEntity = player.level().getBlockEntity(pos);
                if (!(player instanceof ServerPlayer serverPlayer)
                        || !(blockEntity instanceof SpeakerBlockEntity speaker)) return;

                // オーナーまたは OP のみ保存可能
                if (!canModifySpeaker(player, speaker)) {
                    sendOperationResult(serverPlayer, pos, "SAVE", false,
                            "このSpeakerを設定する権限がありません。", "");
                    return;
                }

                AudioBounds bounds = new AudioBounds(shape, radius, width, depth, height);
                speaker.applyLoadedConfig(bounds, curve, redstoneMode, audioFile, subtitleEnabled,
                        trackTitle, subtitle, displayName);
                speaker.setAudioDisplayName(LibraryRef.resolveDisplayName(audioFile));
                SpeakerTomlConfig.save(player.level(), speaker);
                speaker.setChanged();
                speaker.syncConfigToClients();
                sendOperationResult(serverPlayer, pos, "SAVE", true,
                        "Speaker設定を保存しました。", "");
                sendWorldObjectAccess(serverPlayer, pos);
            });
        });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, SAVE_AUDIO_CONTROLLER_CONFIG, (buf, ctx) -> {
            BlockPos pos = buf.readBlockPos();
            String controllerId = buf.readUtf(128);
            RedstoneMode redstoneMode = buf.readEnum(RedstoneMode.class);
            ControllerRetriggerMode retriggerMode = buf.readEnum(ControllerRetriggerMode.class);

            int targetCount = buf.readVarInt();
            if (targetCount < 0 || targetCount > MAX_CONTROLLER_TARGETS) return;
            List<BlockPos> targetOffsets = new ArrayList<>(targetCount);
            for (int i = 0; i < targetCount; i++) {
                targetOffsets.add(new BlockPos(buf.readInt(), buf.readInt(), buf.readInt()));
            }

            int queueCount = buf.readVarInt();
            if (queueCount < 0 || queueCount > MAX_CONTROLLER_QUEUES) return;
            Map<Integer, List<String>> queues = new HashMap<>();
            for (int i = 0; i < queueCount; i++) {
                int signal = buf.readVarInt();
                int entryCount = buf.readVarInt();
                if (signal < 1 || signal > 15 || entryCount < 0 || entryCount > MAX_QUEUE_ENTRIES) return;
                List<String> queue = new ArrayList<>(entryCount);
                for (int j = 0; j < entryCount; j++) {
                    queue.add(buf.readUtf(256));
                }
                queues.put(signal, queue);
            }

            ctx.queue(() -> {
                Player player = ctx.getPlayer();
                if (player == null || player.level() == null) return;

                BlockEntity blockEntity = player.level().getBlockEntity(pos);
                if (!(player instanceof ServerPlayer serverPlayer)
                        || !(blockEntity instanceof AudioControllerBlockEntity controller)) return;
                if (!canModifyController(player, controller, pos)) {
                    sendOperationResult(serverPlayer, pos, "SAVE", false,
                            "このControllerを設定する権限がありません。", "");
                    return;
                }
                if (!targetOffsets.equals(controller.getTargetSpeakerOffsets())
                        && !canLinkControllerTargets(player, controller, targetOffsets)) {
                    sendOperationResult(serverPlayer, pos, "SAVE", false,
                            "Speakerとのリンク権限がないか、所有者の組み合わせが許可されていません。", "");
                    return;
                }

                controller.applyLoadedConfig(controllerId, targetOffsets, queues, redstoneMode, retriggerMode);
                AudioControllerTomlConfig.save(player.level(), controller);
                controller.setChanged();
                controller.syncConfigToClients();
                sendOperationResult(serverPlayer, pos, "SAVE", true,
                        "Controller設定を保存しました。", "");
                sendWorldObjectAccess(serverPlayer, pos);
            });
        });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, TEST_AUDIO_CONTROLLER_SIGNAL, (buf, ctx) -> {
            BlockPos pos = buf.readBlockPos();
            int signal = buf.readVarInt();

            ctx.queue(() -> {
                Player player = ctx.getPlayer();
                if (player == null || !(player.level() instanceof ServerLevel serverLevel)) return;

                BlockEntity blockEntity = player.level().getBlockEntity(pos);
                if (!(blockEntity instanceof AudioControllerBlockEntity controller)) return;
                if (!canTriggerController(player, controller, pos)) return;

                controller.triggerSignal(serverLevel, signal);
            });
        });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, STOP_AUDIO_CONTROLLER_PLAYBACK, (buf, ctx) -> {
            BlockPos pos = buf.readBlockPos();

            ctx.queue(() -> {
                Player player = ctx.getPlayer();
                if (player == null || !(player.level() instanceof ServerLevel serverLevel)) return;

                BlockEntity blockEntity = player.level().getBlockEntity(pos);
                if (!(blockEntity instanceof AudioControllerBlockEntity controller)) return;
                if (!canTriggerController(player, controller, pos)) {
                    player.displayClientMessage(
                            Component.translatable("message.abs.controller.stop_denied"), true);
                    return;
                }

                controller.stopPlayback(serverLevel);
                player.displayClientMessage(
                        Component.translatable("message.abs.controller.stopped"), true);
            });
        });

        // ── ライブラリブラウザ ──────────────────────────────────

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, REQUEST_LIBRARY_FOLDERS, (buf, ctx) -> {
            ctx.queue(() -> {
                Player player = ctx.getPlayer();
                if (!(player instanceof ServerPlayer sp)) return;
                boolean isOp = sp.getServer().getPlayerList().isOp(sp.getGameProfile());
                List<LibraryFolder> folders = ABSLibrary.listAccessible(player.getUUID(), isOp);

                FriendlyByteBuf resp = new FriendlyByteBuf(Unpooled.buffer());
                resp.writeVarInt(folders.size());
                for (LibraryFolder f : folders) {
                    resp.writeUtf(f.id(), 128);
                    resp.writeUtf(f.displayName() != null ? f.displayName() : "", 256);
                    boolean hasParent = f.parentId() != null;
                    resp.writeBoolean(hasParent);
                    if (hasParent) resp.writeUtf(f.parentId(), 128);
                }
                NetworkManager.sendToPlayer(sp, LIBRARY_FOLDERS_RESPONSE, resp);
            });
        });

        NetworkManager.registerReceiver(NetworkManager.Side.C2S, REQUEST_FOLDER_CONTENTS, (buf, ctx) -> {
            String folderId = buf.readUtf(128);

            ctx.queue(() -> {
                Player player = ctx.getPlayer();
                if (!(player instanceof ServerPlayer sp)) return;
                boolean isOp = sp.getServer().getPlayerList().isOp(sp.getGameProfile());
                if (!ABSLibrary.isPublished()) return;
                LibraryAccess.View view = new LibraryAccess(player.getUUID(), () -> isOp).viewForRead();
                if (!view.readable(folderId)) return;

                List<AudioEntry> audioEntries = LibraryAudio.list(folderId);
                List<TtsEntry> ttsEntries = LibraryTts.list(folderId);
                List<SequenceEntry> seqEntries = LibrarySequence.list(folderId).stream().filter(view::canReadSteps).toList();

                FriendlyByteBuf resp = new FriendlyByteBuf(Unpooled.buffer());
                resp.writeUtf(folderId, 128);
                resp.writeVarInt(audioEntries.size());
                for (AudioEntry e : audioEntries) {
                    resp.writeUtf(e.id, 128);
                    resp.writeUtf(e.displayName != null ? e.displayName : "", 256);
                    resp.writeVarInt((int) e.durationTicks);
                }
                resp.writeVarInt(ttsEntries.size());
                for (TtsEntry e : ttsEntries) {
                    resp.writeUtf(e.id, 128);
                    resp.writeUtf(e.displayName != null ? e.displayName : "", 256);
                    resp.writeVarInt((int) e.durationTicks);
                    resp.writeUtf(e.speakerName != null ? e.speakerName : "", 128);
                }
                resp.writeVarInt(seqEntries.size());
                for (SequenceEntry e : seqEntries) {
                    resp.writeUtf(e.id, 128);
                    resp.writeUtf(e.displayName != null ? e.displayName : "", 256);
                }
                NetworkManager.sendToPlayer(sp, FOLDER_CONTENTS_RESPONSE, resp);
            });
        });
    }

    @Environment(EnvType.CLIENT)
    public static void registerClientHandlers() {
        NetworkManager.registerReceiver(NetworkManager.Side.S2C, WORLD_OBJECT_ACCESS_RESPONSE,
                (buf, ctx) -> {
                    BlockPos pos = buf.readBlockPos();
                    String ownerDisplay = buf.readUtf(256);
                    String objectId = buf.readUtf(64);
                    long revision = buf.readLong();
                    boolean canConfigure = buf.readBoolean();
                    boolean canTrigger = buf.readBoolean();
                    boolean canLink = buf.readBoolean();
                    boolean canTransfer = buf.readBoolean();
                    int requestCount = buf.readVarInt();
                    List<WorldObjectTransferInfo> activeTransfers = new ArrayList<>(requestCount);
                    for (int i = 0; i < requestCount; i++) {
                        activeTransfers.add(new WorldObjectTransferInfo(
                                buf.readUtf(36), buf.readUtf(256), buf.readUtf(256),
                                buf.readUtf(64), buf.readBoolean(), buf.readBoolean(),
                                buf.readBoolean()));
                    }
                    WorldObjectAccessInfo access = new WorldObjectAccessInfo(
                            pos, ownerDisplay, objectId, revision, canConfigure,
                            canTrigger, canLink, canTransfer, activeTransfers);
                    ctx.queue(() -> ClientPacketHandler.onWorldObjectAccess(access));
                });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, WORLD_OBJECT_OPERATION_RESULT,
                (buf, ctx) -> {
                    BlockPos pos = buf.readBlockPos();
                    String operation = buf.readUtf(32);
                    boolean success = buf.readBoolean();
                    String message = buf.readUtf(512);
                    String copyValue = buf.readUtf(128);
                    ctx.queue(() -> ClientPacketHandler.onWorldObjectOperationResult(
                            pos, operation, success, message, copyValue));
                });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, OWNERSHIP_MANAGEMENT_STATE,
                (buf, ctx) -> {
                    String currentDisplay = buf.readUtf(256);
                    String lifetimeDisplay = buf.readUtf(128);
                    boolean sessionSelection = buf.readBoolean();
                    boolean operationResult = buf.readBoolean();
                    boolean success = buf.readBoolean();
                    String message = buf.readUtf(512);
                    int count = buf.readVarInt();
                    if (count < 0 || count > WorldObjectPlacementSelections.MAXIMUM_MANAGEMENT_CHOICES) {
                        throw new IllegalArgumentException("invalid ownership management option count");
                    }
                    List<PlacementManagementOption> options = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        options.add(new PlacementManagementOption(
                                buf.readUtf(16), buf.readUtf(128), buf.readUtf(256),
                                buf.readUtf(256), buf.readBoolean(), buf.readBoolean()));
                    }
                    PlacementManagementState state = new PlacementManagementState(
                            currentDisplay, lifetimeDisplay, sessionSelection, options,
                            operationResult, success, message);
                    ctx.queue(() -> AudioBoundsSystemClient.openOwnershipManagement(state));
                });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, OPEN_WEB_UI, (buf, ctx) ->
                ctx.queue(() -> ClientWebServer.INSTANCE.open()));

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, PLAYBACK_SCOPE, (buf, ctx) -> {
            PlaybackScope scope = PlaybackScope.read(buf);
            boolean transition = buf.readBoolean();
            io.github.liquidcatmofu.abs.client.ClientPacketHandler.queuePlayback(ctx,
                    () -> io.github.liquidcatmofu.abs.client.ClientPlaybackScopes.INSTANCE.challenge(scope, transition));
        });
        NetworkManager.registerReceiver(NetworkManager.Side.S2C, PLAY_AUDIO_V2, (buf, ctx) -> {
            PlaybackScope scope = PlaybackScope.read(buf);
            long id = buf.readVarLong();
            PlayAudioPacket packet = PlayAudioPacket.read(buf);
            long receivedAtNanos = System.nanoTime();
            io.github.liquidcatmofu.abs.client.ClientPacketHandler.queuePlayback(ctx,
                    () -> io.github.liquidcatmofu.abs.client.ClientPlaybackScopes.INSTANCE.start(scope, id, packet, receivedAtNanos));
        });
        NetworkManager.registerReceiver(NetworkManager.Side.S2C, STOP_AUDIO_V2, (buf, ctx) -> {
            PlaybackScope scope = PlaybackScope.read(buf);
            long id = buf.readVarLong();
            BlockPos pos = buf.readBlockPos();
            io.github.liquidcatmofu.abs.client.ClientPacketHandler.queuePlayback(ctx,
                    () -> io.github.liquidcatmofu.abs.client.ClientPlaybackScopes.INSTANCE.stop(scope, id, pos));
        });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, PLAY_AUDIO, (buf, ctx) -> {
            PlayAudioPacket packet = PlayAudioPacket.read(buf);
            long receivedAtNanos = System.nanoTime();
            // Login catch-up can arrive before Forge publishes the new client player.
            ctx.queue(() -> ClientPacketHandler.onLegacyPlay(packet, receivedAtNanos));
        });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, STOP_AUDIO, (buf, ctx) -> {
            BlockPos pos = buf.readBlockPos();
            ClientPacketHandler.queuePlayback(ctx, () -> ClientPacketHandler.onLegacyStop(pos));
        });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, AUDIO_TRANSFER_CHUNK, (buf, ctx) -> {
            AudioTransferChunkPacket packet = AudioTransferChunkPacket.read(buf);
            ctx.queue(() -> SpeakerAudioManager.INSTANCE.acceptTransferChunk(
                    packet.token(), packet.totalLength(), packet.offset(), packet.chunk()));
        });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, AUDIO_TRANSFER_ERROR, (buf, ctx) -> {
            AudioTransferErrorPacket packet = AudioTransferErrorPacket.read(buf);
            ctx.queue(() -> SpeakerAudioManager.INSTANCE.failTransfer(
                    packet.token(), packet.message(), packet.retryable()));
        });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, WEB_RPC_RESPONSE_START, (buf, ctx) -> {
            UUID requestId = buf.readUUID();
            int status = buf.readVarInt();
            String contentType = buf.readUtf(128);
            int totalLength = buf.readVarInt();
            byte[] digest = buf.readByteArray(WebRpcProtocol.DIGEST_BYTES);
            ctx.queue(() -> WebRpcClient.INSTANCE.startResponse(
                    requestId, status, contentType, totalLength, digest));
        });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, WEB_RPC_RESPONSE_CHUNK, (buf, ctx) -> {
            UUID requestId = buf.readUUID();
            int totalLength = buf.readVarInt();
            int offset = buf.readVarInt();
            byte[] chunk = buf.readByteArray(WebRpcProtocol.MAX_CHUNK_BYTES);
            ctx.queue(() -> WebRpcClient.INSTANCE.acceptResponseChunk(
                    requestId, totalLength, offset, chunk));
        });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, LIBRARY_FOLDERS_RESPONSE, (buf, ctx) -> {
            int count = buf.readVarInt();
            List<LibraryFolderInfo> folders = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                String id   = buf.readUtf(128);
                String name = buf.readUtf(256);
                String parentId = buf.readBoolean() ? buf.readUtf(128) : null;
                folders.add(new LibraryFolderInfo(id, name, parentId));
            }
            ctx.queue(() -> ClientPacketHandler.onLibraryFoldersResponse(folders));
        });

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, FOLDER_CONTENTS_RESPONSE, (buf, ctx) -> {
            String folderId = buf.readUtf(128);
            int audioCount = buf.readVarInt();
            List<LibraryEntryInfo> audioEntries = new ArrayList<>(audioCount);
            for (int i = 0; i < audioCount; i++) {
                audioEntries.add(new LibraryEntryInfo(
                        buf.readUtf(128), buf.readUtf(256), buf.readVarInt(), "audio", ""));
            }
            int ttsCount = buf.readVarInt();
            List<LibraryEntryInfo> ttsEntries = new ArrayList<>(ttsCount);
            for (int i = 0; i < ttsCount; i++) {
                ttsEntries.add(new LibraryEntryInfo(
                        buf.readUtf(128), buf.readUtf(256), buf.readVarInt(), "tts", buf.readUtf(128)));
            }
            int seqCount = buf.readVarInt();
            List<LibraryEntryInfo> seqEntries = new ArrayList<>(seqCount);
            for (int i = 0; i < seqCount; i++) {
                seqEntries.add(new LibraryEntryInfo(
                        buf.readUtf(128), buf.readUtf(256), 0, "sequence", ""));
            }
            ctx.queue(() -> ClientPacketHandler.onFolderContentsResponse(folderId, audioEntries, ttsEntries, seqEntries));
        });
    }

    /** プレイヤーがスピーカーの設定を変更できるか: オーナーまたは OP。オーナー未設定なら誰でも可。 */
    private static void sendWorldObjectAccess(ServerPlayer player, BlockPos pos) {
        BlockEntity blockEntity = player.level().getBlockEntity(pos);
        if (!(blockEntity instanceof OwnedWorldObject owned)
                || player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5,
                pos.getZ() + 0.5) > MAX_CONFIG_DISTANCE_SQR) {
            sendOperationResult(player, pos, "ACCESS", false,
                    "対象のABS機器が見つからないか、遠すぎます。", "");
            return;
        }
        WorldObjectIdentity identity = owned.getWorldObjectIdentity();
        FriendlyByteBuf response = new FriendlyByteBuf(Unpooled.buffer());
        response.writeBlockPos(pos);
        response.writeUtf(ownerDisplay(player, identity), 256);
        response.writeUtf(identity == null ? "" : identity.objectId().toString(), 64);
        response.writeLong(identity == null ? -1L : identity.ownershipRevision());
        response.writeBoolean(can(player, identity, SpeechPermission.WORLD_OBJECT_CONFIGURE));
        response.writeBoolean(can(player, identity, SpeechPermission.WORLD_OBJECT_TRIGGER));
        response.writeBoolean(can(player, identity, SpeechPermission.WORLD_OBJECT_LINK));
        response.writeBoolean(can(player, identity, SpeechPermission.WORLD_OBJECT_TRANSFER));
        List<io.github.liquidcatmofu.abs.authorization.OwnershipTransferRequest> activeTransfers =
                identity == null ? List.of()
                : SpeechAuthorizationServiceRegistry.management().transfers()
                .visibleActive(SpeechActorRef.player(player.getUUID()),
                        player.getServer().getPlayerList().isOp(player.getGameProfile()), Instant.now())
                .stream().filter(value -> value.objectId().equals(identity.objectId())).toList();
        response.writeVarInt(activeTransfers.size());
        for (var transfer : activeTransfers) {
            boolean canAccept = canTransferForOwner(player, transfer.target(), transfer);
            boolean canCancel = canTransferForOwner(player, transfer.source(), transfer);
            response.writeUtf(transfer.requestId().toString(), 36);
            response.writeUtf(ownerDisplay(player, transfer.source()), 256);
            response.writeUtf(ownerDisplay(player, transfer.target()), 256);
            response.writeUtf(DISPLAY_TIME.format(transfer.expiresAt()), 64);
            response.writeBoolean(canAccept);
            response.writeBoolean(canAccept
                    && transfer.status() == io.github.liquidcatmofu.abs.authorization.OwnershipTransferStatus.PENDING);
            response.writeBoolean(canCancel);
        }
        NetworkManager.sendToPlayer(player, WORLD_OBJECT_ACCESS_RESPONSE, response);
    }

    public static void openOwnershipManagement(
            ServerPlayer player, boolean operationResult, boolean success, String message) {
        boolean operator = player.getServer().getPlayerList().isOp(player.getGameProfile());
        Instant now = Instant.now();
        var selection = WorldObjectPlacementSelections.currentSelection(player);
        var choices = WorldObjectPlacementSelections.managementChoices(
                player, operator, now);
        FriendlyByteBuf response = new FriendlyByteBuf(Unpooled.buffer());
        response.writeUtf(placementOwnerDisplay(player, selection.owner()), 256);
        String lifetime = selection.expiresAt().map(expiresAt -> now.isBefore(expiresAt)
                        ? "終了: " + DISPLAY_TIME.format(expiresAt)
                        : "期限切れ（選び直してください）")
                .orElse("変更またはログアウトまで");
        response.writeUtf(lifetime, 128);
        response.writeBoolean(selection.expiresAt().isEmpty());
        response.writeBoolean(operationResult);
        response.writeBoolean(success);
        response.writeUtf(message == null ? "" : message, 512);
        response.writeVarInt(choices.size());
        for (var choice : choices) {
            response.writeUtf(choice.owner().kind().name(), 16);
            response.writeUtf(choice.owner().organizationId()
                    .map(OrganizationId::value).orElse(""), 128);
            response.writeUtf(choice.displayName(), 256);
            response.writeUtf(choice.detail(), 256);
            response.writeBoolean(choice.selectable());
            response.writeBoolean(choice.selected());
        }
        NetworkManager.sendToPlayer(player, OWNERSHIP_MANAGEMENT_STATE, response);
    }

    private static void handleWorldObjectTransfer(
            ServerPlayer player, BlockPos pos, String action, String value1, String value2) {
        BlockEntity blockEntity = player.level().getBlockEntity(pos);
        if (!(blockEntity instanceof OwnedWorldObject owned)
                || owned.getWorldObjectIdentity() == null
                || player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5,
                pos.getZ() + 0.5) > MAX_CONFIG_DISTANCE_SQR) {
            sendOperationResult(player, pos, "TRANSFER", false,
                    "対象のABS機器が見つからないか、遠すぎます。", "");
            return;
        }
        boolean operator = player.getServer().getPlayerList().isOp(player.getGameProfile());
        SpeechActorRef actor = SpeechActorRef.player(player.getUUID());
        OwnershipTransferOperations service = SpeechAuthorizationServiceRegistry.management().transfers();
        try {
            switch (action.toUpperCase(java.util.Locale.ROOT)) {
                case "REQUEST" -> {
                    WorldObjectOwner target = transferTarget(player, value1, value2);
                    var request = service.request(actor, operator, owned.getWorldObjectIdentity(),
                            target, Instant.now(), OwnershipTransferService.DEFAULT_EXPIRY);
                    sendOperationResult(player, pos, "TRANSFER", true,
                            "所有権移転を申請しました。requestIdを相手へ渡してください。",
                            request.requestId().toString());
                    sendWorldObjectAccess(player, pos);
                }
                case "ACCEPT" -> {
                    UUID requestId = UUID.fromString(value1.strip());
                    service.accept(requestId, actor, operator, Instant.now());
                    WorldObjectIdentity completed = service.complete(
                            requestId, actor, owned.getWorldObjectIdentity(), Instant.now());
                    owned.reconcileCommittedOwnership(completed);
                    sendOperationResult(player, pos, "TRANSFER", true,
                            "所有権移転を承認・完了しました。", "");
                    sendWorldObjectAccess(player, pos);
                }
                case "REJECT" -> {
                    service.reject(UUID.fromString(value1.strip()), actor, operator,
                            Instant.now(), value2);
                    sendOperationResult(player, pos, "TRANSFER", true,
                            "所有権移転を拒否しました。", "");
                    sendWorldObjectAccess(player, pos);
                }
                case "CANCEL" -> {
                    service.cancel(UUID.fromString(value1.strip()), actor, operator, Instant.now());
                    sendOperationResult(player, pos, "TRANSFER", true,
                            "所有権移転を取り消しました。", "");
                    sendWorldObjectAccess(player, pos);
                }
                default -> throw new IllegalArgumentException("未対応の移転操作です");
            }
        } catch (Exception exception) {
            String detail = exception.getMessage() == null
                    ? exception.getClass().getSimpleName() : exception.getMessage();
            sendOperationResult(player, pos, "TRANSFER", false,
                    "所有権移転が拒否されました: " + detail, "");
        }
    }

    private static WorldObjectOwner transferTarget(
            ServerPlayer actor, String kind, String targetValue) {
        return switch (kind.toUpperCase(java.util.Locale.ROOT)) {
            case "PERSONAL" -> {
                ServerPlayer target = actor.getServer().getPlayerList()
                        .getPlayerByName(targetValue.strip());
                if (target != null) yield WorldObjectOwner.personal(target.getUUID());
                try {
                    yield WorldObjectOwner.personal(UUID.fromString(targetValue.strip()));
                } catch (IllegalArgumentException exception) {
                    throw new IllegalArgumentException(
                            "Personalの移転先はオンラインのプレイヤー名またはUUIDで指定してください");
                }
            }
            case "ORGANIZATION" -> WorldObjectOwner.organization(new OrganizationId(targetValue));
            case "PUBLIC" -> WorldObjectOwner.publicOwnership();
            default -> throw new IllegalArgumentException("移転先種別が不正です");
        };
    }

    private static void sendOperationResult(
            ServerPlayer player, BlockPos pos, String operation,
            boolean success, String message, String copyValue) {
        FriendlyByteBuf response = new FriendlyByteBuf(Unpooled.buffer());
        response.writeBlockPos(pos);
        response.writeUtf(operation, 32);
        response.writeBoolean(success);
        response.writeUtf(message, 512);
        response.writeUtf(copyValue == null ? "" : copyValue, 128);
        NetworkManager.sendToPlayer(player, WORLD_OBJECT_OPERATION_RESULT, response);
        if (!success) player.displayClientMessage(Component.literal("[ABS] " + message), true);
    }

    private static boolean can(
            ServerPlayer player, WorldObjectIdentity identity, SpeechPermission permission) {
        return WorldObjectAccess.can(player, identity, permission);
    }

    private static String ownerDisplay(ServerPlayer player, WorldObjectIdentity identity) {
        if (identity == null) return "Uninitialized";
        return ownerDisplay(player, identity.owner());
    }

    private static String ownerDisplay(ServerPlayer player, WorldObjectOwner owner) {
        return switch (owner.kind()) {
            case PERSONAL -> {
                UUID playerId = owner.playerId().orElseThrow();
                ServerPlayer online = player.getServer().getPlayerList().getPlayer(playerId);
                String name = online == null
                        ? player.getServer().getProfileCache().get(playerId)
                        .map(profile -> profile.getName()).orElse("名前不明")
                        : online.getGameProfile().getName();
                yield "Personal: " + name;
            }
            case ORGANIZATION -> {
                OrganizationId organizationId = owner.organizationId().orElseThrow();
                String displayName = SpeechAuthorizationServiceRegistry.management().directory().organizations().stream()
                        .filter(value -> value.id().equals(organizationId))
                        .map(value -> value.displayName()).findFirst().orElse(organizationId.value());
                yield "Organization: " + displayName + " (" + organizationId + ")";
            }
            case PUBLIC -> "Public";
        };
    }

    private static boolean canTransferForOwner(
            ServerPlayer player, WorldObjectOwner owner,
            io.github.liquidcatmofu.abs.authorization.OwnershipTransferRequest transfer) {
        return WorldObjectAccess.can(player, new WorldObjectIdentity(
                transfer.objectId(), owner, transfer.expectedOwnershipRevision()),
                SpeechPermission.WORLD_OBJECT_TRANSFER);
    }

    private static String placementOwnerDisplay(ServerPlayer player, WorldObjectOwner owner) {
        return switch (owner.kind()) {
            case PERSONAL -> "Personal/" + player.getGameProfile().getName();
            case ORGANIZATION -> {
                OrganizationId organizationId = owner.organizationId().orElseThrow();
                String displayName = SpeechAuthorizationServiceRegistry.management().directory().organizations().stream()
                        .filter(value -> value.id().equals(organizationId))
                        .map(value -> value.displayName()).findFirst().orElse(organizationId.value());
                yield "Organization/" + displayName;
            }
            case PUBLIC -> "Public";
        };
    }

    private static boolean canModifySpeaker(Player player, SpeakerBlockEntity speaker) {
        if (!(player instanceof ServerPlayer serverPlayer)) return false;
        BlockPos pos = speaker.getBlockPos();
        if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
                > MAX_CONFIG_DISTANCE_SQR) return false;
        return WorldObjectAccess.can(serverPlayer, speaker.getWorldObjectIdentity(),
                SpeechPermission.WORLD_OBJECT_CONFIGURE);
    }

    /** コントローラーの所有者またはOPで、対象ブロックの近くにいる場合のみ操作可能。 */
    private static boolean canModifyController(Player player, AudioControllerBlockEntity controller, BlockPos pos) {
        if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
                > MAX_CONFIG_DISTANCE_SQR) {
            return false;
        }
        return player instanceof ServerPlayer serverPlayer
                && WorldObjectAccess.can(serverPlayer, controller.getWorldObjectIdentity(),
                SpeechPermission.WORLD_OBJECT_CONFIGURE);
    }

    private static boolean canTriggerController(Player player,
                                                AudioControllerBlockEntity controller,
                                                BlockPos pos) {
        if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
                > MAX_CONFIG_DISTANCE_SQR) return false;
        return player instanceof ServerPlayer serverPlayer
                && WorldObjectAccess.can(serverPlayer, controller.getWorldObjectIdentity(),
                SpeechPermission.WORLD_OBJECT_TRIGGER);
    }

    private static boolean canLinkControllerTargets(Player player,
                                                    AudioControllerBlockEntity controller,
                                                    List<BlockPos> targetOffsets) {
        if (!(player instanceof ServerPlayer serverPlayer)
                || controller.getWorldObjectIdentity() == null) return false;
        if (!WorldObjectAccess.can(serverPlayer, controller.getWorldObjectIdentity(),
                SpeechPermission.WORLD_OBJECT_LINK)) return targetOffsets.isEmpty();
        for (BlockPos offset : targetOffsets) {
            BlockPos targetPos = controller.getBlockPos().offset(offset);
            if (!(player.level().getBlockEntity(targetPos) instanceof SpeakerBlockEntity speaker)
                    || speaker.getWorldObjectIdentity() == null
                    || !WorldObjectAccessPolicy.linkOwnersCompatible(
                    controller.getWorldObjectIdentity().owner(),
                    speaker.getWorldObjectIdentity().owner())
                    || !WorldObjectAccess.can(serverPlayer, speaker.getWorldObjectIdentity(),
                    SpeechPermission.WORLD_OBJECT_LINK)) {
                return false;
            }
        }
        return true;
    }
}
