package io.github.liquidcatmofu.abs.server;

import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.PlayerEvent;
import io.github.liquidcatmofu.abs.audio.FfmpegSupport;
import io.github.liquidcatmofu.abs.authorization.DefaultSpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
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
        PlayerEvent.PLAYER_JOIN.register(SpeakerPlaybackTracker::syncPlayer);
        PlayerEvent.PLAYER_QUIT.register(player -> {
            AudioTransferService.playerDisconnected(player.getUUID());
            WebRpcService.playerDisconnected(player);
        });

        LifecycleEvent.SERVER_STARTING.register(server -> {
            var worldRoot = server.getWorldPath(LevelResource.ROOT);
            ABSLibrary.init(worldRoot);
            try {
                ServerAudioCache.init(worldRoot);
                SpeechAudioAssetStore.init(worldRoot);
                SpeechCatalog.init(worldRoot);
                PronunciationDictionary.init(worldRoot);
                authorizationService = new DefaultSpeechAuthorizationService();
                SpeechAuthorizationServiceRegistry.set(authorizationService);
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Failed to initialize ABS audio stores", e);
            }
            FfmpegSupport.runStartupCheck();
            AudioTransferService.start();
            WebRpcService.start(server);
            LibraryCacheMaintenance.start();
        });

        LifecycleEvent.SERVER_STOPPING.register(server -> {
            LibraryCacheMaintenance.stop();
            AudioTransferService.stop();
            WebRpcService.stop();
            FfmpegSupport.stop();
            WebSessionStore.clear();
            SpeakerPlaybackTracker.clear();
            SpeechAuthorizationServiceRegistry.clear(authorizationService);
            authorizationService = null;
        });
    }
}
