package io.github.liquidcatmofu.abs.client;

import io.github.liquidcatmofu.abs.client.audio.SpeakerAudioManager;
import io.github.liquidcatmofu.abs.client.gui.LibraryBrowserScreen;
import io.github.liquidcatmofu.abs.client.gui.WorldObjectOperationScreen;
import io.github.liquidcatmofu.abs.client.subtitle.SubtitleOverlayManager;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.UUID;

@Environment(EnvType.CLIENT)
public final class ClientPacketHandler {
    private ClientPacketHandler() {}

    public static void onPlayAudio(BlockPos pos, UUID token, String contentHash,
                                   String trackTitle, String subtitle, int audioDurationTicks,
                                   long playbackOffsetMillis, int subtitleDurationTicks,
                                   long receivedAtNanos) {
        SpeakerAudioManager.INSTANCE.play(
                pos, token, contentHash, audioDurationTicks, playbackOffsetMillis, receivedAtNanos);
        long queuedNanos = Math.max(0L, System.nanoTime() - receivedAtNanos);
        int queuedTicks = (int) Math.min(Integer.MAX_VALUE, queuedNanos / 50_000_000L);
        SubtitleOverlayManager.INSTANCE.show(
                pos, trackTitle, subtitle, Math.max(0, subtitleDurationTicks - queuedTicks));
    }

    public static void onStopAudio(BlockPos pos) {
        SpeakerAudioManager.INSTANCE.stop(pos);
        SubtitleOverlayManager.INSTANCE.clear(pos);
    }

    public static void onLibraryFoldersResponse(List<LibraryFolderInfo> folders) {
        if (Minecraft.getInstance().screen instanceof LibraryBrowserScreen browser) {
            browser.onFoldersReceived(folders);
        }
    }

    public static void onFolderContentsResponse(String folderId, List<LibraryEntryInfo> audio,
                                                List<LibraryEntryInfo> tts, List<LibraryEntryInfo> seqs) {
        if (Minecraft.getInstance().screen instanceof LibraryBrowserScreen browser) {
            browser.onContentsReceived(folderId, audio, tts, seqs);
        }
    }

    public static void onWorldObjectAccess(WorldObjectAccessInfo access) {
        if (Minecraft.getInstance().screen instanceof WorldObjectOperationScreen screen
                && screen.worldObjectPos().equals(access.pos())) {
            screen.onWorldObjectAccess(access);
        }
    }

    public static void onWorldObjectOperationResult(
            BlockPos pos, String operation, boolean success,
            String message, String copyValue) {
        if (Minecraft.getInstance().screen instanceof WorldObjectOperationScreen screen
                && screen.worldObjectPos().equals(pos)) {
            screen.onWorldObjectOperationResult(operation, success, message, copyValue);
        }
    }
}
