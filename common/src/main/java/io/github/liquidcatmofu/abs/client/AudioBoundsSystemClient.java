package io.github.liquidcatmofu.abs.client;

import dev.architectury.networking.NetworkManager;
import dev.architectury.event.events.client.ClientGuiEvent;
import dev.architectury.event.events.client.ClientPlayerEvent;
import dev.architectury.event.events.client.ClientTickEvent;
import io.github.liquidcatmofu.abs.client.audio.SpeakerAudioManager;
import io.github.liquidcatmofu.abs.client.gui.AudioControllerConfigScreen;
import io.github.liquidcatmofu.abs.client.gui.OwnershipManagementScreen;
import io.github.liquidcatmofu.abs.client.gui.SpeakerConfigScreen;
import io.github.liquidcatmofu.abs.client.subtitle.SubtitleHudRenderer;
import io.github.liquidcatmofu.abs.client.subtitle.SubtitleOverlayManager;
import io.github.liquidcatmofu.abs.client.web.WebRpcClient;
import io.github.liquidcatmofu.abs.client.web.ClientWebServer;
import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;

@Environment(EnvType.CLIENT)
public final class AudioBoundsSystemClient {
    private AudioBoundsSystemClient() {
    }

    public static void init() {
        ABSNetwork.registerClientHandlers();
        ClientGuiEvent.RENDER_HUD.register(SubtitleHudRenderer::render);
        ClientTickEvent.CLIENT_POST.register(client -> {
            SpeakerAudioManager.INSTANCE.tick(client);
            ClientPlaybackScopes.INSTANCE.tick(client);
            SubtitleOverlayManager.INSTANCE.tick();
        });
        ClientPlayerEvent.CLIENT_PLAYER_QUIT.register(player -> {
            ClientPlaybackScopes.INSTANCE.disconnected();
            WebRpcClient.INSTANCE.clear();
            ClientWebServer.INSTANCE.stop();
            SubtitleOverlayManager.INSTANCE.clear();
        });
    }

    public static void openSpeakerConfigScreen(BlockPos pos) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new SpeakerConfigScreen(pos, minecraft.screen));
    }

    public static void openAudioControllerConfigScreen(BlockPos pos) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new AudioControllerConfigScreen(pos, minecraft.screen));
    }

    public static void openOwnershipManagement(PlacementManagementState state) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof OwnershipManagementScreen screen) {
            screen.updateState(state);
        } else {
            minecraft.setScreen(new OwnershipManagementScreen(state));
        }
    }

    public static void stopAudioControllerPlayback(BlockPos pos) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeBlockPos(pos);
        NetworkManager.sendToServer(ABSNetwork.STOP_AUDIO_CONTROLLER_PLAYBACK, buf);
    }
}
