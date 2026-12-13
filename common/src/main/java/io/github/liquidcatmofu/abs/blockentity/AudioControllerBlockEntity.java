package io.github.liquidcatmofu.abs.blockentity;

import io.github.liquidcatmofu.abs.library.BlockLibrary;
import io.github.liquidcatmofu.abs.library.LibraryAccess;
import io.github.liquidcatmofu.abs.authorization.WorldObjectIdentity;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.authorization.WorldObjectAccessPolicy;
import io.github.liquidcatmofu.abs.data.ControllerRetriggerMode;
import io.github.liquidcatmofu.abs.data.RedstoneMode;
import io.github.liquidcatmofu.abs.init.ABSBlockEntities;
import io.github.liquidcatmofu.abs.library.LibraryRef;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class AudioControllerBlockEntity extends BlockEntity implements OwnedWorldObject {
    private static final String KEY_CONTROLLER_ID       = "ControllerId";
    private static final String KEY_TARGET_SPEAKERS      = "TargetSpeakers";
    private static final String KEY_REDSTONE_QUEUES      = "RedstoneQueues";
    private static final String KEY_QUEUE_DISPLAY_NAMES  = "QueueDisplayNames";
    private static final String KEY_REDSTONE_MODE        = "RedstoneMode";
    private static final String KEY_RETRIGGER_MODE       = "RetriggerMode";

    private String controllerId = "";
    private List<BlockPos> targetSpeakerOffsets = List.of();
    private Map<Integer, List<String>> redstoneQueues     = Map.of();
    private Map<Integer, List<String>> queueDisplayNames  = Map.of();
    private RedstoneMode redstoneMode = RedstoneMode.PULSE;
    private ControllerRetriggerMode retriggerMode = ControllerRetriggerMode.RESTART;
    private WorldObjectIdentity worldObjectIdentity;
    private int lastRedstoneSignal;
    private boolean needsInitialRedstoneSync = true;
    private boolean needsOwnershipReconciliation = true;

    private List<ControllerQueuePlan.Step> activeQueue = List.of();
    private int activeQueueIndex;
    private boolean activeQueueHadPlayableTrack;
    private int pendingRestartSignal;
    private long nextTrackTick = -1L;

    public AudioControllerBlockEntity(BlockPos pos, BlockState state) {
        super(ABSBlockEntities.AUDIO_CONTROLLER.get(), pos, state);
    }

    public String getControllerId() {
        return controllerId;
    }

    public List<BlockPos> getTargetSpeakerOffsets() {
        return targetSpeakerOffsets;
    }

    public Map<Integer, List<String>> getRedstoneQueues() {
        return redstoneQueues;
    }

    public Map<Integer, List<String>> getQueueDisplayNames() {
        return queueDisplayNames;
    }

    public RedstoneMode getRedstoneMode() {
        return redstoneMode;
    }

    public ControllerRetriggerMode getRetriggerMode() {
        return retriggerMode;
    }

    public WorldObjectIdentity getWorldObjectIdentity() {
        return worldObjectIdentity;
    }

    public boolean ownershipReady() { return !needsOwnershipReconciliation; }

    public void initializePersonalOwnership(UUID playerId) {
        initializeOwnership(WorldObjectOwner.personal(playerId));
    }

    public void initializeOwnership(WorldObjectOwner owner) {
        if (worldObjectIdentity != null) {
            throw new IllegalStateException("controller ownership is already initialized");
        }
        worldObjectIdentity = WorldObjectIdentity.placed(owner);
        needsOwnershipReconciliation = false;
        setChanged();
    }

    public void applyCommittedOwnership(WorldObjectOwner target, long expectedRevision) {
        if (worldObjectIdentity == null) {
            throw new IllegalStateException("controller ownership is not initialized");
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
            throw new IllegalArgumentException("invalid reconciled controller ownership");
        }
        worldObjectIdentity = identity;
        setChanged();
        syncToClients();
    }

    public void applyLoadedConfig(
            String controllerId,
            List<BlockPos> targetSpeakerOffsets,
            Map<Integer, List<String>> redstoneQueues,
            RedstoneMode redstoneMode,
            ControllerRetriggerMode retriggerMode
    ) {
        this.controllerId         = controllerId == null ? "" : controllerId;
        this.targetSpeakerOffsets = List.copyOf(targetSpeakerOffsets);
        this.redstoneQueues       = Map.copyOf(redstoneQueues);
        this.redstoneMode         = redstoneMode == null ? RedstoneMode.PULSE : redstoneMode;
        this.retriggerMode        = retriggerMode == null ? ControllerRetriggerMode.RESTART : retriggerMode;
        setChanged();
    }

    public void syncConfigToClients() {
        syncToClients();
    }

    public void syncRedstoneState(int signal) {
        int clampedSignal = ControllerSignalTransition.clampSignal(signal);
        int previousSignal = lastRedstoneSignal;
        lastRedstoneSignal = clampedSignal;

        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }

        switch (ControllerSignalTransition.onSignalChange(redstoneMode, previousSignal, clampedSignal)) {
            case START -> triggerSignal(serverLevel, clampedSignal);
            case STOP -> stopPlayback(serverLevel);
            case NONE, RESTART -> {
            }
        }
    }

    public void triggerSignal(ServerLevel level, int signal) {
        int clampedSignal = Math.max(1, Math.min(15, signal));
        switch (ControllerSignalTransition.onTrigger(isPlaybackActive(), retriggerMode)) {
            case STOP -> {
                stopPlayback(level);
                return;
            }
            case RESTART -> stopQueue();
            case START -> {
            }
            case NONE -> throw new IllegalStateException("Trigger transition cannot be NONE");
        }

        startQueueForSignal(level, clampedSignal);
    }

    public void stopPlayback(ServerLevel level) {
        stopQueue();
        stopTargets(level);
    }

    private boolean isPlaybackActive() {
        return nextTrackTick >= 0L || !activeQueue.isEmpty();
    }

    private void startQueueForSignal(ServerLevel level, int signal) {
        List<String> queue = redstoneQueues.get(signal);
        if (queue == null || queue.isEmpty()) {
            return;
        }

        if (!ownershipReady() || worldObjectIdentity == null) { stopQueue(); return; }
        try {
            activeQueue = BlockLibrary.locked(null, false, access ->
                    ControllerQueuePlan.expand(queue, (folder, id) -> java.util.Optional.of(
                            access.expand(LibraryRef.of(folder, "sequence", id), worldObjectIdentity.owner(), List.of()))));
        } catch (LibraryAccess.Denied denied) {
            stopQueue();
            return;
        }
        activeQueueIndex = 0;
        activeQueueHadPlayableTrack = false;
        pendingRestartSignal = 0;
        nextTrackTick = level.getGameTime();
        runNextQueueEntry(level);
    }

    private void runNextQueueEntry(ServerLevel level) {
        while (activeQueueIndex < activeQueue.size()) {
            ControllerQueuePlan.Step step = activeQueue.get(activeQueueIndex++);
            String audioFile = step.audioRef() == null ? "" : step.audioRef().trim();
            if (audioFile.isEmpty()) {
                continue;
            }

            int durationTicks = playTrackOnTargets(level,
                    new BlockLibrary.Track(audioFile, step.sequence(), step.index()));
            if (durationTicks > 0) {
                activeQueueHadPlayableTrack = true;
                nextTrackTick = ControllerQueueTiming.afterTrack(
                        level.getGameTime(), durationTicks, step.delayAfterTicks());
                return;
            }
        }

        switch (ControllerQueueTiming.onQueueExhausted(
                redstoneMode, lastRedstoneSignal, activeQueueHadPlayableTrack)) {
            case RESTART -> scheduleQueueRestart(level, lastRedstoneSignal);
            case STOP -> stopQueue();
        }
    }

    private int playTrackOnTargets(ServerLevel level, BlockLibrary.Track track) {
        if (!ownershipReady() || worldObjectIdentity == null) return -1;
        int duration = -1;
        for (BlockPos offset : targetSpeakerOffsets) {
            BlockPos pos = worldPosition.offset(offset);
            if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker)) continue;
            int started = speaker.startTrack(level, track, this);
            if (started > 0) duration = started;
        }
        return duration;
    }

    private void stopQueue() {
        activeQueue = List.of();
        activeQueueIndex = 0;
        activeQueueHadPlayableTrack = false;
        pendingRestartSignal = 0;
        nextTrackTick = -1L;
    }

    private void scheduleQueueRestart(ServerLevel level, int signal) {
        activeQueue = List.of();
        activeQueueIndex = 0;
        activeQueueHadPlayableTrack = false;
        pendingRestartSignal = signal;
        nextTrackTick = ControllerQueueTiming.restartOnNextTick(level.getGameTime());
    }

    private void stopTargets(ServerLevel level) {
        for (BlockPos relativePos : targetSpeakerOffsets) {
            BlockPos targetPos = worldPosition.offset(relativePos);
            if (level.getBlockEntity(targetPos) instanceof SpeakerBlockEntity speaker) {
                if (worldObjectIdentity == null || speaker.getWorldObjectIdentity() == null
                        || !WorldObjectAccessPolicy.linkOwnersCompatible(
                        worldObjectIdentity.owner(), speaker.getWorldObjectIdentity().owner())) {
                    continue;
                }
                speaker.stopPlaying(level);
            }
        }
    }

    private void syncToClients() {
        if (level != null) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putString(KEY_CONTROLLER_ID, controllerId);
        tag.put(KEY_TARGET_SPEAKERS, writeTargetSpeakers());
        tag.put(KEY_REDSTONE_QUEUES, writeRedstoneQueues());
        tag.putString(KEY_REDSTONE_MODE, redstoneMode.name());
        tag.putString(KEY_RETRIGGER_MODE, retriggerMode.name());
        WorldObjectIdentityNbt.save(tag, worldObjectIdentity);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        controllerId        = tag.getString(KEY_CONTROLLER_ID);
        targetSpeakerOffsets = readTargetSpeakers(tag.getList(KEY_TARGET_SPEAKERS, Tag.TAG_COMPOUND));
        redstoneQueues      = readRedstoneQueues(tag.getCompound(KEY_REDSTONE_QUEUES));
        queueDisplayNames   = readQueueDisplayNames(tag.getCompound(KEY_QUEUE_DISPLAY_NAMES));
        redstoneMode        = RedstoneMode.fromString(tag.getString(KEY_REDSTONE_MODE));
        retriggerMode       = ControllerRetriggerMode.fromString(tag.getString(KEY_RETRIGGER_MODE));
        worldObjectIdentity = WorldObjectIdentityNbt.load(tag).orElse(null);
        needsOwnershipReconciliation = true;
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, AudioControllerBlockEntity controller) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }

        io.github.liquidcatmofu.abs.server.WorldObjectLocator.register(
                serverLevel, pos, controller);

        if (controller.needsOwnershipReconciliation) {
            controller.needsOwnershipReconciliation = false;
            io.github.liquidcatmofu.abs.server.WorldObjectOwnershipReconciliation.reconcile(controller);
        }

        if (controller.needsInitialRedstoneSync) {
            controller.needsInitialRedstoneSync = false;
            controller.syncRedstoneState(serverLevel.getBestNeighborSignal(pos));
        }

        if (ControllerQueueTiming.isDue(controller.nextTrackTick, serverLevel.getGameTime())) {
            if (controller.pendingRestartSignal > 0) {
                int signal = controller.pendingRestartSignal;
                controller.pendingRestartSignal = 0;
                controller.startQueueForSignal(serverLevel, signal);
                return;
            }

            controller.runNextQueueEntry(serverLevel);
        }
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = new CompoundTag();
        saveAdditional(tag);
        // Preserve the update shape without broadcasting private Library names.
        CompoundTag names = new CompoundTag();
        redstoneQueues.forEach((signal, refs) -> {
            ListTag labels = new ListTag();
            refs.forEach(ref -> labels.add(StringTag.valueOf("")));
            names.put(signal.toString(), labels);
        });
        tag.put(KEY_QUEUE_DISPLAY_NAMES, names);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    private ListTag writeTargetSpeakers() {
        ListTag list = new ListTag();
        for (BlockPos offset : targetSpeakerOffsets) {
            CompoundTag entry = new CompoundTag();
            entry.putInt("X", offset.getX());
            entry.putInt("Y", offset.getY());
            entry.putInt("Z", offset.getZ());
            list.add(entry);
        }
        return list;
    }

    private CompoundTag writeRedstoneQueues() {
        CompoundTag tag = new CompoundTag();
        for (Map.Entry<Integer, List<String>> entry : redstoneQueues.entrySet()) {
            ListTag queueList = new ListTag();
            for (String audioFile : entry.getValue()) {
                queueList.add(StringTag.valueOf(audioFile));
            }
            tag.put(Integer.toString(entry.getKey()), queueList);
        }
        return tag;
    }

    private List<BlockPos> readTargetSpeakers(ListTag list) {
        List<BlockPos> offsets = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            offsets.add(new BlockPos(entry.getInt("X"), entry.getInt("Y"), entry.getInt("Z")));
        }
        return List.copyOf(offsets);
    }

    private Map<Integer, List<String>> readQueueDisplayNames(CompoundTag tag) {
        Map<Integer, List<String>> result = new HashMap<>();
        for (String key : tag.getAllKeys()) {
            try {
                int signal = Integer.parseInt(key);
                ListTag list = tag.getList(key, Tag.TAG_STRING);
                List<String> names = new ArrayList<>();
                for (int i = 0; i < list.size(); i++) names.add(list.getString(i));
                result.put(signal, List.copyOf(names));
            } catch (NumberFormatException ignored) {}
        }
        return Map.copyOf(result);
    }

    private Map<Integer, List<String>> readRedstoneQueues(CompoundTag tag) {
        Map<Integer, List<String>> queues = new HashMap<>();
        for (String key : tag.getAllKeys()) {
            try {
                int signal = Integer.parseInt(key);
                ListTag queueList = tag.getList(key, Tag.TAG_STRING);
                List<String> queue = new ArrayList<>();
                for (int i = 0; i < queueList.size(); i++) {
                    queue.add(queueList.getString(i));
                }
                if (!queue.isEmpty()) {
                    queues.put(signal, List.copyOf(queue));
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return Map.copyOf(queues);
    }

}
