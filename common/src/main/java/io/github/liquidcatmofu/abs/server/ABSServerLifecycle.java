package io.github.liquidcatmofu.abs.server;

import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.PlayerEvent;
import dev.architectury.event.events.common.BlockEvent;
import dev.architectury.event.EventResult;
import io.github.liquidcatmofu.abs.audio.FfmpegSupport;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.library.LibraryChanges;
import io.github.liquidcatmofu.abs.authorization.DefaultSpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.blockentity.AudioControllerBlockEntity;
import io.github.liquidcatmofu.abs.blockentity.SpeakerBlockEntity;
import io.github.liquidcatmofu.abs.command.ABSCommands;
import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import io.github.liquidcatmofu.abs.init.ABSBlocks;
import io.github.liquidcatmofu.abs.library.ABSLibrary;
import io.github.liquidcatmofu.abs.library.LibraryCacheMaintenance;
import io.github.liquidcatmofu.abs.server.web.WebSessionStore;
import io.github.liquidcatmofu.abs.server.web.WebRpcService;
import io.github.liquidcatmofu.abs.speech.SpeechCatalog;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionary;
import net.minecraft.world.level.storage.LevelResource;

public class ABSServerLifecycle {
    private static SpeechAuthorizationService authorizationService;

    public static void register() {
        BlockEvent.PLACE.register((level, pos, state, placer) -> {
            boolean isOwnedAbsObject = state.is(ABSBlocks.SPEAKER.get())
                    || state.is(ABSBlocks.AUDIO_CONTROLLER.get());
            // Fabric invokes the Architectury placement callback during client prediction as
            // well as on the authoritative server. Rejecting LocalPlayer here cancels only the
            // predicted interaction, so the server-placed block later appears without a hand
            // swing. Ownership authority belongs exclusively to the server-side callback.
            if (isOwnedAbsObject && level instanceof net.minecraft.server.level.ServerLevel) {
                if (!(placer instanceof net.minecraft.server.level.ServerPlayer player)) {
                    return EventResult.interruptFalse();
                }
                boolean operator = player.getServer().getPlayerList()
                        .isOp(player.getGameProfile());
                if (WorldObjectPlacementSelections.ownerForPlacement(
                        player, operator, java.time.Instant.now()).isEmpty()) {
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                            "[ABS] 選択した設置帰属は期限切れ、または現在の権限では使用できません。帰属を選び直してください。"), false);
                    return EventResult.interruptFalse();
                }
            }
            return EventResult.pass();
        });
        BlockEvent.BREAK.register((level, pos, state, player, experience) -> {
            var blockEntity = level.getBlockEntity(pos);
            var identity = blockEntity instanceof SpeakerBlockEntity speaker
                    ? speaker.getWorldObjectIdentity()
                    : blockEntity instanceof AudioControllerBlockEntity controller
                    ? controller.getWorldObjectIdentity()
                    : null;
            if (blockEntity instanceof SpeakerBlockEntity
                    || blockEntity instanceof AudioControllerBlockEntity) {
                return WorldObjectAccess.can(player, identity, SpeechPermission.WORLD_OBJECT_BREAK)
                        ? EventResult.pass() : EventResult.interruptFalse();
            }
            return EventResult.pass();
        });
        PlayerEvent.PLAYER_JOIN.register(SpeakerPlaybackTracker::syncPlayer);
        PlayerEvent.CHANGE_DIMENSION.register((player, from, to) -> SpeakerPlaybackDelivery.transition(player, to));
        PlayerEvent.PLAYER_RESPAWN.register((player, conqueredEnd) ->
                SpeakerPlaybackDelivery.transition(player, player.serverLevel().dimension()));
        PlayerEvent.PLAYER_QUIT.register(player -> {
            SpeakerPlaybackDelivery.disconnected(player);
            AudioTransferService.playerDisconnected(player.getUUID());
            WorldObjectPlacementSelections.playerDisconnected(player.getUUID());
            WebRpcService.playerDisconnected(player);
        });

        LifecycleEvent.SERVER_STARTING.register(server -> {
            ABSCommands.clearTransientConfirmations();
            WorldObjectLocator.clear();
            var worldRoot = server.getWorldPath(LevelResource.ROOT);
            WorldOwnershipConfig.load(worldRoot);
            ABSLibrary.init(worldRoot, server);
            try {
                ManagementState.open(worldRoot);
                LibraryChanges.recover();
                ServerAudioCache.init(worldRoot);
                SpeechAudioAssetStore.init(worldRoot);
                SpeechCatalog.init(worldRoot);
                PronunciationDictionary.init(worldRoot);
                authorizationService = new DefaultSpeechAuthorizationService();
                SpeechAuthorizationServiceRegistry.set(authorizationService);
                WorldObjectPlacementSelections.start(authorizationService);
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Failed to initialize ABS audio stores", e);
            }
            FfmpegSupport.runStartupCheck();
            AudioTransferService.start();
            WebRpcService.start(server);
            LibraryCacheMaintenance.start();
        });

        LifecycleEvent.SERVER_STOPPING.register(server -> {
            ABSCommands.clearTransientConfirmations();
            WorldObjectLocator.clear();
            LibraryCacheMaintenance.stop();
            AudioTransferService.stop();
            WebRpcService.stop();
            FfmpegSupport.stop();
            WebSessionStore.clear();
            SpeakerPlaybackDelivery.clear();
            SpeakerPlaybackTracker.stopAll(server);
            SpeechAuthorizationServiceRegistry.clear(authorizationService);
            WorldObjectPlacementSelections.stop();
            WorldOwnershipConfig.reset();
            authorizationService = null;
        });
    }
}
