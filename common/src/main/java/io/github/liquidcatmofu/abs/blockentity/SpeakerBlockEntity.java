package io.github.liquidcatmofu.abs.blockentity;

import dev.architectury.networking.NetworkManager;
import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.audio.OggAudioDuration;
import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.audio.PlaybackTiming;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.data.AudioBounds;
import io.github.liquidcatmofu.abs.data.FalloffCurve;
import io.github.liquidcatmofu.abs.data.RedstoneMode;
import io.github.liquidcatmofu.abs.init.ABSBlockEntities;
import io.github.liquidcatmofu.abs.network.ABSNetwork;
import io.github.liquidcatmofu.abs.network.PlayAudioPacket;
import io.github.liquidcatmofu.abs.library.LibraryRef;
import io.github.liquidcatmofu.abs.server.AudioTransferService;
import io.github.liquidcatmofu.abs.server.SpeakerPlaybackTracker;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public class SpeakerBlockEntity extends BlockEntity implements OwnedWorldObject {
    private static final String KEY_BOUNDS           = "Bounds";
    private static final String KEY_CURVE            = "FalloffCurve";
    private static final String KEY_AUDIO_FILE       = "AudioFile";
    private static final String KEY_TRACK_TITLE      = "TrackTitle";
    private static final String KEY_SUBTITLE         = "Subtitle";
    private static final String KEY_SUBTITLE_ENABLED = "SubtitleEnabled";
    private static final String KEY_REDSTONE_MODE    = "RedstoneMode";
    private static final String KEY_DISPLAY_NAME      = "DisplayName";
    private static final String KEY_AUDIO_DISPLAY_NAME = "AudioDisplayName";

    private AudioBounds  bounds      = AudioBounds.DEFAULT;
    private FalloffCurve falloffCurve = FalloffCurve.LOGARITHMIC;
    private RedstoneMode redstoneMode = RedstoneMode.LEVEL;
    private String       audioFile   = "";
    private String       trackTitle  = "";
    private String       subtitle    = "";
    private boolean      subtitleEnabled = false;
    private String       displayName      = "";
    private WorldObjectIdentity worldObjectIdentity;
    private String       audioDisplayName = "";
    private boolean      redstonePowered = false;
    private boolean needsOwnershipReconciliation = true;

    // 再生状態はトランジェント（NBT 保存しない）
    private boolean playing = false;
    private boolean needsInitialRedstoneSync = true;
    private long playbackEndsAtTick = -1L;
    private long playbackStartedAtNanos = -1L;

    public SpeakerBlockEntity(BlockPos pos, BlockState state) {
        super(ABSBlockEntities.SPEAKER.get(), pos, state);
    }

    public AudioBounds  getBounds()      { return bounds;       }
    public FalloffCurve getFalloffCurve() { return falloffCurve; }
    public String       getAudioFile()   { return audioFile;    }
    public String       getTrackTitle()  { return trackTitle;   }
    public String       getSubtitle()    { return subtitle;     }
    public boolean      isSubtitleEnabled() { return subtitleEnabled; }
    public boolean      isPlaying()      { return playing;      }
    public boolean      isRedstonePowered() { return redstonePowered; }
    public RedstoneMode getRedstoneMode() { return redstoneMode; }
    public String       getDisplayName()      { return displayName;      }
    public WorldObjectIdentity getWorldObjectIdentity() { return worldObjectIdentity; }
    public String       getAudioDisplayName() { return audioDisplayName; }

    public void setBounds(AudioBounds bounds) {
        this.bounds = bounds;
        setChanged();
        syncToClients();
    }

    public void setFalloffCurve(FalloffCurve curve) {
        this.falloffCurve = curve;
        setChanged();
        syncToClients();
    }

    public void setRedstoneMode(RedstoneMode redstoneMode) {
        this.redstoneMode = redstoneMode == null ? RedstoneMode.LEVEL : redstoneMode;
        setChanged();
        syncToClients();
    }

    public void setAudioFile(String audioFile) {
        this.audioFile = audioFile;
        setChanged();
    }

    public void setTrackTitle(String trackTitle) {
        this.trackTitle = trackTitle == null ? "" : trackTitle;
        setChanged();
    }

    public void setSubtitle(String subtitle) {
        this.subtitle = subtitle == null ? "" : subtitle;
        setChanged();
    }

    public void setSubtitleEnabled(boolean subtitleEnabled) {
        this.subtitleEnabled = subtitleEnabled;
        setChanged();
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName == null ? "" : displayName;
        setChanged();
    }

    public void initializePersonalOwnership(UUID playerId) {
        initializeOwnership(WorldObjectOwner.personal(playerId));
    }

    public void initializeOwnership(WorldObjectOwner owner) {
        if (worldObjectIdentity != null) {
            throw new IllegalStateException("speaker ownership is already initialized");
        }
        worldObjectIdentity = WorldObjectIdentity.placed(owner);
        setChanged();
    }

    public void applyCommittedOwnership(WorldObjectOwner target, long expectedRevision) {
        if (worldObjectIdentity == null) {
            throw new IllegalStateException("speaker ownership is not initialized");
        }
        worldObjectIdentity = worldObjectIdentity.transfer(target, expectedRevision);
        setChanged();
        syncToClients();
    }

    @Override
    public void reconcileCommittedOwnership(WorldObjectIdentity identity) {
        if (identity == null || worldObjectIdentity == null
                || !identity.objectId().equals(worldObjectIdentity.objectId())
                || identity.ownershipRevision() < worldObjectIdentity.ownershipRevision()
                || (identity.ownershipRevision() == worldObjectIdentity.ownershipRevision()
                && !identity.equals(worldObjectIdentity))) {
            throw new IllegalArgumentException("invalid reconciled speaker ownership");
        }
        worldObjectIdentity = identity;
        setChanged();
        syncToClients();
    }

    public void setAudioDisplayName(String name) {
        this.audioDisplayName = name == null ? "" : name;
        setChanged();
    }

    public void applyLoadedConfig(AudioBounds bounds, FalloffCurve curve, RedstoneMode redstoneMode,
                                  String audioFile, boolean subtitleEnabled, String trackTitle,
                                  String subtitle, String displayName) {
        this.bounds = bounds;
        this.falloffCurve = curve;
        this.redstoneMode = redstoneMode == null ? RedstoneMode.LEVEL : redstoneMode;
        this.audioFile = audioFile == null ? "" : audioFile;
        this.subtitleEnabled = subtitleEnabled;
        this.trackTitle = trackTitle == null ? "" : trackTitle;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.displayName = displayName == null ? "" : displayName;
        // Ownership is authoritative in BlockEntity NBT and is never imported from TOML.
        setChanged();
    }

    public void syncConfigToClients() {
        syncToClients();
    }

    public void syncRedstoneState(ServerLevel level, boolean powered) {
        boolean wasPowered = this.redstonePowered;
        this.redstonePowered = powered;
        switch (SpeakerSignalTransition.onSignalChange(
                redstoneMode, wasPowered, powered, playing)) {
            case START -> startPlaying(level);
            case STOP -> stopPlaying(level);
            case NONE -> {
            }
        }
    }

    /** 範囲内の全プレイヤーへ PlayAudioPacket を送信して再生を開始する。 */
    public void startPlaying(ServerLevel level) {
        if (audioFile.isEmpty()) {
            AudioBoundsSystem.LOGGER.warn("ABS: audioFile not configured for SpeakerBlock at {}", worldPosition);
            return;
        }
        if (!AudioTransferService.isRunning()) {
            AudioBoundsSystem.LOGGER.warn("ABS: audio transfer service is not running");
            return;
        }

        LibraryRef.ResolvedAudio resolved = LibraryRef.resolveAudio(audioFile).orElse(null);
        if (resolved == null) {
            AudioBoundsSystem.LOGGER.warn("ABS: Could not resolve audio ref: {}", audioFile);
            return;
        }
        Path path = resolved.path();
        String contentHash = AudioContent.isSha256(resolved.contentHash()) ? resolved.contentHash() : "";

        long durationTicks;
        try {
            durationTicks = OggAudioDuration.readDurationTicks(path);
        } catch (IOException e) {
            AudioBoundsSystem.LOGGER.warn("ABS: failed to read audio duration for SpeakerBlock at {}: {}", worldPosition, path, e);
            return;
        }

        playing = true;
        playbackEndsAtTick = level.getGameTime() + durationTicks;
        playbackStartedAtNanos = System.nanoTime();
        SpeakerPlaybackTracker.track(level, worldPosition);

        for (ServerPlayer player : level.players()) {
            sendPlaybackTo(player, path, contentHash, durationTicks, 0L);
        }
    }

    /** Sends the currently playing audio to a player who joined after playback began. */
    public void syncPlaybackTo(ServerPlayer player) {
        if (!playing || !(level instanceof ServerLevel serverLevel)
                || player.serverLevel() != serverLevel || !isWithinDeliveryRange(player)) {
            return;
        }
        LibraryRef.ResolvedAudio resolved = LibraryRef.resolveAudio(audioFile).orElse(null);
        if (resolved == null) return;
        long durationTicks;
        try {
            durationTicks = OggAudioDuration.readDurationTicks(resolved.path());
        } catch (IOException e) {
            AudioBoundsSystem.LOGGER.warn(
                    "ABS: failed to sync active SpeakerBlock audio at {}: {}", worldPosition, resolved.path(), e);
            return;
        }
        String contentHash = AudioContent.isSha256(resolved.contentHash()) ? resolved.contentHash() : "";
        long playbackOffsetMillis = PlaybackTiming.offsetMillis(
                durationTicks, playbackStartedAtNanos, System.nanoTime());
        if (playbackOffsetMillis >= durationTicks * 50L) return;
        sendPlaybackTo(player, resolved.path(), contentHash, durationTicks, playbackOffsetMillis);
    }

    /** 範囲内の全プレイヤーへ StopAudioPacket を送信して再生を停止する。 */
    public void stopPlaying(ServerLevel level) {
        playing = false;
        playbackEndsAtTick = -1L;
        playbackStartedAtNanos = -1L;
        SpeakerPlaybackTracker.untrack(level, worldPosition);
        Vec3 center = Vec3.atCenterOf(worldPosition);
        double maxRange = getMaxRange() * 2;

        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(center) <= maxRange * maxRange) {
                FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                buf.writeBlockPos(worldPosition);
                NetworkManager.sendToPlayer(player, ABSNetwork.STOP_AUDIO, buf);
            }
        }
    }

    private void sendPlaybackTo(ServerPlayer player, Path path, String contentHash,
                                long durationTicks, long playbackOffsetMillis) {
        if (!isWithinDeliveryRange(player)) return;
        UUID token = AudioTransferService.generateToken(path, player.getUUID());
        int boundedDurationTicks = (int) Math.min(Integer.MAX_VALUE, durationTicks);
        long boundedOffsetMillis = Math.min(boundedDurationTicks * 50L, playbackOffsetMillis);
        int elapsedSubtitleTicks = (int) Math.min(
                boundedDurationTicks, (boundedOffsetMillis + 49L) / 50L);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        new PlayAudioPacket(worldPosition, token, contentHash,
                subtitleEnabled ? displayTrackTitle() : "",
                subtitleEnabled ? subtitle : "",
                boundedDurationTicks,
                boundedOffsetMillis,
                boundedDurationTicks - elapsedSubtitleTicks).write(buf);
        NetworkManager.sendToPlayer(player, ABSNetwork.PLAY_AUDIO, buf);
    }

    private boolean isWithinDeliveryRange(ServerPlayer player) {
        Vec3 center = Vec3.atCenterOf(worldPosition);
        double maxRange = getMaxRange() * 2;
        return player.distanceToSqr(center) <= maxRange * maxRange;
    }

    /** bounds から最大有効半径を算出する。 */
    private double getMaxRange() {
        return switch (bounds.getShape()) {
            case SPHERE, CYLINDER -> bounds.getRadius();
            case BOX              -> Math.max(bounds.getWidth(), Math.max(bounds.getDepth(), bounds.getHeight())) / 2.0;
            case HEMISPHERE       -> Math.max(bounds.getRadius(), bounds.getHeight());
        };
    }

    private String displayTrackTitle() {
        return SubtitleDisplayText.trackTitle(trackTitle, audioDisplayName);
    }

    private void syncToClients() {
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        CompoundTag boundsTag = new CompoundTag();
        bounds.save(boundsTag);
        tag.put(KEY_BOUNDS, boundsTag);
        tag.putString(KEY_CURVE, falloffCurve.name());
        tag.putString(KEY_AUDIO_FILE, audioFile);
        tag.putString(KEY_TRACK_TITLE, trackTitle);
        tag.putString(KEY_SUBTITLE, subtitle);
        tag.putBoolean(KEY_SUBTITLE_ENABLED, subtitleEnabled);
        tag.putString(KEY_REDSTONE_MODE, redstoneMode.name());
        tag.putString(KEY_DISPLAY_NAME, displayName);
        tag.putString(KEY_AUDIO_DISPLAY_NAME, audioDisplayName);
        WorldObjectIdentityNbt.save(tag, worldObjectIdentity);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains(KEY_BOUNDS)) {
            bounds = AudioBounds.load(tag.getCompound(KEY_BOUNDS));
        }
        if (tag.contains(KEY_CURVE)) {
            falloffCurve = FalloffCurve.fromString(tag.getString(KEY_CURVE));
        }
        if (tag.contains(KEY_REDSTONE_MODE)) {
            redstoneMode = RedstoneMode.fromString(tag.getString(KEY_REDSTONE_MODE));
        }
        if (tag.contains(KEY_AUDIO_FILE)) {
            audioFile = tag.getString(KEY_AUDIO_FILE);
        }
        if (tag.contains(KEY_TRACK_TITLE)) {
            trackTitle = tag.getString(KEY_TRACK_TITLE);
        }
        if (tag.contains(KEY_SUBTITLE)) {
            subtitle = tag.getString(KEY_SUBTITLE);
        }
        if (tag.contains(KEY_SUBTITLE_ENABLED)) {
            subtitleEnabled = tag.getBoolean(KEY_SUBTITLE_ENABLED);
        }
        if (tag.contains(KEY_DISPLAY_NAME)) {
            displayName = tag.getString(KEY_DISPLAY_NAME);
        }
        if (tag.contains(KEY_AUDIO_DISPLAY_NAME)) {
            audioDisplayName = tag.getString(KEY_AUDIO_DISPLAY_NAME);
        }
        worldObjectIdentity = WorldObjectIdentityNbt.load(tag).orElse(null);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, SpeakerBlockEntity speaker) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }

        io.github.liquidcatmofu.abs.server.WorldObjectLocator.register(
                serverLevel, pos, speaker);

        if (speaker.needsOwnershipReconciliation) {
            speaker.needsOwnershipReconciliation = false;
            io.github.liquidcatmofu.abs.server.WorldObjectOwnershipReconciliation.reconcile(speaker);
        }

        if (speaker.needsInitialRedstoneSync) {
            speaker.needsInitialRedstoneSync = false;
            speaker.syncRedstoneState(serverLevel, serverLevel.hasNeighborSignal(pos));
        }

        if (speaker.playing && speaker.playbackEndsAtTick >= 0L && serverLevel.getGameTime() >= speaker.playbackEndsAtTick) {
            if (speaker.redstoneMode == RedstoneMode.LEVEL && speaker.redstonePowered) {
                speaker.startPlaying(serverLevel);
            } else {
                speaker.playing = false;
                speaker.playbackEndsAtTick = -1L;
                speaker.playbackStartedAtNanos = -1L;
                SpeakerPlaybackTracker.untrack(serverLevel, pos);
            }
        }
    }

    @Override
    public void setRemoved() {
        if (level instanceof ServerLevel serverLevel) {
            SpeakerPlaybackTracker.untrack(serverLevel, worldPosition);
        }
        super.setRemoved();
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = new CompoundTag();
        saveAdditional(tag);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

}
