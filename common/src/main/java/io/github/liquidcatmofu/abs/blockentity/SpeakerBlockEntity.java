package io.github.liquidcatmofu.abs.blockentity;

import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.audio.OggAudioDuration;
import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.data.AudioBounds;
import io.github.liquidcatmofu.abs.data.FalloffCurve;
import io.github.liquidcatmofu.abs.data.RedstoneMode;
import io.github.liquidcatmofu.abs.init.ABSBlockEntities;
import io.github.liquidcatmofu.abs.library.BlockLibrary;
import io.github.liquidcatmofu.abs.library.LibraryAccess;
import io.github.liquidcatmofu.abs.authorization.WorldObjectId;
import io.github.liquidcatmofu.abs.server.AudioTransferService;
import io.github.liquidcatmofu.abs.server.SpeakerPlaybackDelivery;
import io.github.liquidcatmofu.abs.server.SpeakerPlaybackSession;
import io.github.liquidcatmofu.abs.server.SpeakerPlaybackTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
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
    private SpeakerPlaybackSession playback;
    private Source source;
    private record Source(BlockLibrary.Track track, BlockPos controllerPos, WorldObjectId controllerId) {
        BlockLibrary.Media resolve(ServerLevel level, SpeakerBlockEntity speaker, BlockLibrary access) {
            if (!speaker.ownershipReady() || speaker.worldObjectIdentity == null) throw new LibraryAccess.Denied();
            WorldObjectOwner controller = null;
            if (controllerPos != null) {
                if (!level.hasChunkAt(controllerPos)
                        || !(level.getBlockEntity(controllerPos) instanceof AudioControllerBlockEntity be)
                        || !be.ownershipReady() || be.getWorldObjectIdentity() == null
                        || !controllerId.equals(be.getWorldObjectIdentity().objectId())
                        || !be.getTargetSpeakerOffsets().contains(speaker.getBlockPos().subtract(controllerPos)))
                    throw new LibraryAccess.Denied();
                controller = be.getWorldObjectIdentity().owner();
            }
            return access.resolve(track, controller, speaker.worldObjectIdentity.owner());
        }
    }
    private boolean needsInitialRedstoneSync = true;

    public SpeakerBlockEntity(BlockPos pos, BlockState state) {
        super(ABSBlockEntities.SPEAKER.get(), pos, state);
    }

    public AudioBounds  getBounds()      { return bounds;       }
    public FalloffCurve getFalloffCurve() { return falloffCurve; }
    public String       getAudioFile()   { return audioFile;    }
    public String       getTrackTitle()  { return trackTitle;   }
    public String       getSubtitle()    { return subtitle;     }
    public boolean      isSubtitleEnabled() { return subtitleEnabled; }
    public boolean      isPlaying()      { return playback != null; }
    public long playbackId() { return playback == null ? 0 : playback.id(); }

    /** The server is shutting down and can no longer deliver playback notifications. */
    public void clearPlayback() { playback = null; source = null; }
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

    public boolean ownershipReady() { return !needsOwnershipReconciliation; }

    public void initializePersonalOwnership(UUID playerId) {
        initializeOwnership(WorldObjectOwner.personal(playerId));
    }

    public void initializeOwnership(WorldObjectOwner owner) {
        if (worldObjectIdentity != null) {
            throw new IllegalStateException("speaker ownership is already initialized");
        }
        worldObjectIdentity = WorldObjectIdentity.placed(owner);
        needsOwnershipReconciliation = false;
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
                redstoneMode, wasPowered, powered, isPlaying())) {
            case START -> startPlaying(level);
            case STOP -> stopPlaying(level);
            case NONE -> {
            }
        }
    }

    /** 範囲内の全プレイヤーへ PlayAudioPacket を送信して再生を開始する。 */
    public void startPlaying(ServerLevel level) {
        startTrack(level, new BlockLibrary.Track(audioFile), null);
    }

    int startTrack(ServerLevel level, BlockLibrary.Track track, AudioControllerBlockEntity controller) {
        if (!AudioTransferService.isRunning() || level != getLevel()) return -1;
        Source next = controller == null ? new Source(track, null, null)
                : new Source(track, controller.getBlockPos(), controller.getWorldObjectIdentity().objectId());
        try {
            var media = BlockLibrary.locked(null, false, access -> next.resolve(level, this, access));
            // Inspect the actual generation outside both locks, then reauthorize and compare before publishing.
            byte[] bytes = AudioTransferService.readAudio(media.path());
            if (!media.hash().equals(AudioContent.sha256(bytes))) return -1;
            long ticks = OggAudioDuration.readDurationTicks(bytes);
            return BlockLibrary.locked(null, false, access -> {
                if (!media.equals(next.resolve(level, this, access))) return -1;
                stopPlaying(level);
                source = next;
                playback = SpeakerPlaybackSession.start(track.ref(), media.path(), media.hash(), ticks,
                        level.getGameTime(), System.nanoTime(), subtitleEnabled ? displayTrackTitle() : "",
                        subtitleEnabled ? subtitle : "");
                SpeakerPlaybackTracker.track(level, worldPosition);
                for (ServerPlayer player : level.players()) {
                    if (isWithinDeliveryRange(player)) SpeakerPlaybackDelivery.start(player, worldPosition, playback, 0L);
                }
                return playback.durationTicks();
            });
        } catch (LibraryAccess.Denied denied) {
            return -1;
        } catch (IOException invalid) {
            AudioBoundsSystem.LOGGER.warn("ABS: invalid playback media at {}", worldPosition, invalid);
            return -1;
        }
    }

    /** A new listener or byte transfer must still be authorized for this exact running interval. */
    public boolean deliver(long sessionId, java.util.function.Consumer<SpeakerPlaybackSession> send) {
        if (!(level instanceof ServerLevel serverLevel) || playback == null || playback.id() != sessionId
                || source == null || serverLevel.getGameTime() >= playback.endsAtTick()
                || playback.offsetMillis(System.nanoTime()) >= playback.durationTicks() * 50L) return false;
        try {
            return BlockLibrary.locked(null, false, access -> {
                source.resolve(serverLevel, this, access);
                if (!Files.isRegularFile(playback.path(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
                send.accept(playback);
                return true;
            });
        } catch (LibraryAccess.Denied denied) {
            return false;
        }
    }

    /** Sends the currently playing audio to a player who joined after playback began. */
    public void syncPlaybackTo(ServerPlayer player) {
        SpeakerPlaybackSession current = playback;
        if (current == null || !(level instanceof ServerLevel serverLevel)
                || player.serverLevel() != serverLevel || !isWithinDeliveryRange(player)) {
            return;
        }
        long offsetMillis = current.offsetMillis(System.nanoTime());
        if (serverLevel.getGameTime() >= current.endsAtTick() || offsetMillis >= current.durationTicks() * 50L) return;
        deliver(current.id(), session -> SpeakerPlaybackDelivery.start(player, worldPosition, session, offsetMillis));
    }

    /** 範囲内の全プレイヤーへ StopAudioPacket を送信して再生を停止する。 */
    public void stopPlaying(ServerLevel level) {
        SpeakerPlaybackSession stopped = playback;
        if (stopped == null) return;
        clearPlayback();
        SpeakerPlaybackTracker.untrack(level, worldPosition);

        for (ServerPlayer player : level.players()) {
            if (isWithinDeliveryRange(player)) SpeakerPlaybackDelivery.stop(player, worldPosition, stopped);
        }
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
        needsOwnershipReconciliation = true;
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

        if (speaker.playback != null && serverLevel.getGameTime() >= speaker.playback.endsAtTick()) {
            speaker.stopPlaying(serverLevel);
            if (speaker.redstoneMode == RedstoneMode.LEVEL && speaker.redstonePowered) {
                speaker.startPlaying(serverLevel);
            }
        }
    }

    @Override
    public void setRemoved() {
        if (level instanceof ServerLevel serverLevel) {
            stopPlaying(serverLevel);
        }
        super.setRemoved();
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = new CompoundTag();
        saveAdditional(tag);
        // Block updates go to all observers; a static TTS name can contain its private text.
        if (io.github.liquidcatmofu.abs.library.LibraryRef.isLibRef(audioFile))
            tag.putString(KEY_AUDIO_DISPLAY_NAME, "");
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

}
