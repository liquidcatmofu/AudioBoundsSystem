package io.github.liquidcatmofu.abs.forge.gametest;

import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.blockentity.SpeakerBlockEntity;
import io.github.liquidcatmofu.abs.blockentity.AudioControllerBlockEntity;
import io.github.liquidcatmofu.abs.data.AudioBounds;
import io.github.liquidcatmofu.abs.data.BoundsShape;
import io.github.liquidcatmofu.abs.data.ControllerRetriggerMode;
import io.github.liquidcatmofu.abs.data.FalloffCurve;
import io.github.liquidcatmofu.abs.data.RedstoneMode;
import io.github.liquidcatmofu.abs.init.ABSBlocks;
import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.library.ABSLibrary;
import io.github.liquidcatmofu.abs.library.LibraryFolder;
import io.github.liquidcatmofu.abs.library.LibraryAccess;
import io.github.liquidcatmofu.abs.library.LibrarySequence;
import io.github.liquidcatmofu.abs.library.LibraryRef;
import io.github.liquidcatmofu.abs.library.SequenceStep;
import io.github.liquidcatmofu.abs.authorization.WorldObjectOwner;
import io.github.liquidcatmofu.abs.server.BlockSettings;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;
import io.github.liquidcatmofu.abs.server.SpeakerPlaybackSession;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

@GameTestHolder(AudioBoundsSystem.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ABSGameTests {
    private ABSGameTests() {}

    @GameTest(template = "empty")
    public static void speakerBlockCreatesItsBlockEntity(GameTestHelper helper) {
        BlockPos position = new BlockPos(1, 1, 1);
        helper.setBlock(position, ABSBlocks.SPEAKER.get());

        helper.assertTrue(helper.getBlockEntity(position) instanceof SpeakerBlockEntity,
                "Speaker block did not create a SpeakerBlockEntity");
        SpeakerBlockEntity speaker = (SpeakerBlockEntity) helper.getBlockEntity(position);
        helper.assertTrue(!speaker.isSubtitleEnabled(), "Subtitles should be disabled by default");
        passed(helper, "speakerBlockCreatesItsBlockEntity");
    }

    @GameTest(template = "empty")
    public static void speakerConfigurationSurvivesNbtRoundTrip(GameTestHelper helper) {
        BlockPos position = new BlockPos(1, 1, 1);
        helper.setBlock(position, ABSBlocks.SPEAKER.get());
        SpeakerBlockEntity original = (SpeakerBlockEntity) helper.getBlockEntity(position);
        UUID owner = UUID.fromString("12345678-1234-5678-1234-567812345678");
        AudioBounds bounds = new AudioBounds(BoundsShape.BOX, 7, 12, 14, 16);
        original.applyLoadedConfig(bounds, FalloffCurve.LINEAR, RedstoneMode.PULSE,
                "abs:folder/audio/example", false, "Title", "Subtitle", "Platform Speaker");
        original.initializePersonalOwnership(owner);
        var objectId = original.getWorldObjectIdentity().objectId();
        original.setAudioDisplayName("Example Audio");

        SpeakerBlockEntity restored = new SpeakerBlockEntity(
                helper.absolutePos(position), original.getBlockState());
        restored.load(original.getUpdateTag());

        helper.assertTrue(restored.getBounds().getShape() == BoundsShape.BOX, "Bounds shape was not restored");
        helper.assertTrue(restored.getBounds().getWidth() == 12, "Bounds width was not restored");
        helper.assertTrue(restored.getFalloffCurve() == FalloffCurve.LINEAR, "Falloff curve was not restored");
        helper.assertTrue(restored.getRedstoneMode() == RedstoneMode.PULSE, "Redstone mode was not restored");
        helper.assertTrue(restored.getAudioFile().equals("abs:folder/audio/example"), "Audio ref was not restored");
        helper.assertTrue(!restored.isSubtitleEnabled(), "Subtitle setting was not restored");
        helper.assertTrue(restored.getTrackTitle().equals("Title"), "Track title was not restored");
        helper.assertTrue(restored.getSubtitle().equals("Subtitle"), "Subtitle was not restored");
        helper.assertTrue(restored.getDisplayName().equals("Platform Speaker"), "Display name was not restored");
        helper.assertTrue(restored.getAudioDisplayName().equals("Example Audio"), "Audio name was not restored");
        helper.assertTrue(objectId.equals(restored.getWorldObjectIdentity().objectId()),
                "World object ID was not restored");
        helper.assertTrue(owner.equals(restored.getWorldObjectIdentity().owner().playerId().orElseThrow()),
                "Owner was not restored");
        helper.assertTrue(restored.getWorldObjectIdentity().ownershipRevision() == 0,
                "Ownership revision was not restored");
        passed(helper, "speakerConfigurationSurvivesNbtRoundTrip");
    }

    @GameTest(template = "empty")
    public static void controllerConfigurationSurvivesNbtRoundTrip(GameTestHelper helper) {
        BlockPos position = new BlockPos(1, 1, 1);
        helper.setBlock(position, ABSBlocks.AUDIO_CONTROLLER.get());
        AudioControllerBlockEntity original = (AudioControllerBlockEntity) helper.getBlockEntity(position);
        UUID owner = UUID.fromString("87654321-4321-8765-4321-876543218765");
        List<BlockPos> targets = List.of(new BlockPos(2, 0, 0), new BlockPos(-2, 1, 3));
        Map<Integer, List<String>> queues = Map.of(
                1, List.of("abs:first"),
                15, List.of("abs:second", "abs:third"));
        original.applyLoadedConfig("station-controller", targets, queues,
                RedstoneMode.LEVEL, ControllerRetriggerMode.STOP);
        original.initializePersonalOwnership(owner);
        var objectId = original.getWorldObjectIdentity().objectId();

        AudioControllerBlockEntity restored = new AudioControllerBlockEntity(
                helper.absolutePos(position), original.getBlockState());
        restored.load(original.getUpdateTag());

        helper.assertTrue(restored.getControllerId().equals("station-controller"), "Controller ID was not restored");
        helper.assertTrue(restored.getTargetSpeakerOffsets().equals(targets), "Speaker targets were not restored");
        helper.assertTrue(restored.getRedstoneQueues().equals(queues), "Redstone queues were not restored");
        helper.assertTrue(restored.getRedstoneMode() == RedstoneMode.LEVEL, "Redstone mode was not restored");
        helper.assertTrue(restored.getRetriggerMode() == ControllerRetriggerMode.STOP,
                "Retrigger mode was not restored");
        helper.assertTrue(objectId.equals(restored.getWorldObjectIdentity().objectId()),
                "World object ID was not restored");
        helper.assertTrue(owner.equals(restored.getWorldObjectIdentity().owner().playerId().orElseThrow()),
                "Owner was not restored");
        helper.assertTrue(restored.getWorldObjectIdentity().ownershipRevision() == 0,
                "Ownership revision was not restored");
        passed(helper, "controllerConfigurationSurvivesNbtRoundTrip");
    }

    @GameTest(template = "empty", timeoutTicks = 80)
    public static void controllerPlaysConfiguredSpeakerQueue(GameTestHelper helper) {
        BlockPos controllerPos = new BlockPos(1, 1, 1);
        BlockPos speakerPos = new BlockPos(2, 1, 1);
        helper.setBlock(controllerPos, ABSBlocks.AUDIO_CONTROLLER.get());
        helper.setBlock(speakerPos, ABSBlocks.SPEAKER.get());
        AudioControllerBlockEntity controller = (AudioControllerBlockEntity) helper.getBlockEntity(controllerPos);
        SpeakerBlockEntity speaker = (SpeakerBlockEntity) helper.getBlockEntity(speakerPos);

        UUID owner = UUID.randomUUID();
        controller.initializePersonalOwnership(owner);
        speaker.initializePersonalOwnership(owner);

        BlockPos secondPos = new BlockPos(1, 1, 2);
        helper.setBlock(secondPos, ABSBlocks.SPEAKER.get());
        var second = (SpeakerBlockEntity) helper.getBlockEntity(secondPos);
        second.initializePersonalOwnership(owner);

        AudioFixture fixture;
        try {
            fixture = createAudioFixture(owner, "controller_fixture", 20);
        } catch (Exception e) {
            helper.fail("Could not create controller audio fixture: " + e);
            return;
        }

        controller.applyLoadedConfig("gametest-controller", List.of(new BlockPos(1, 0, 0), new BlockPos(0, 0, 1)),
                Map.of(15, List.of(fixture.ref())),
                RedstoneMode.PULSE, ControllerRetriggerMode.RESTART);
        controller.triggerSignal(helper.getLevel(), 15);
        helper.assertTrue(speaker.isPlaying() && second.isPlaying(), "Controller did not start both speakers");
        helper.assertTrue(speaker.getAudioFile().isEmpty(), "Controller did not restore the speaker audio ref");

        helper.runAfterDelay(25, () -> {
            try {
                helper.assertTrue(!speaker.isPlaying() && !second.isPlaying(), "Target speakers did not finish fixture playback");
                fixture.close();
                passed(helper, "controllerPlaysConfiguredSpeakerQueue");
            } catch (Exception e) {
                helper.fail("Could not complete controller fixture test: " + e);
            }
        });
    }

    @GameTest(template = "empty")
    public static void speakerHonorsLevelAndPulseTransitions(GameTestHelper helper) {
        BlockPos speakerPos = new BlockPos(1, 1, 1);
        helper.setBlock(speakerPos, ABSBlocks.SPEAKER.get());
        SpeakerBlockEntity speaker = (SpeakerBlockEntity) helper.getBlockEntity(speakerPos);

        UUID owner = UUID.randomUUID();
        speaker.initializePersonalOwnership(owner);
        try (AudioFixture fixture = createAudioFixture(owner, "speaker_signal_fixture", 40)) {
            speaker.applyLoadedConfig(AudioBounds.DEFAULT, FalloffCurve.LINEAR, RedstoneMode.LEVEL,
                    fixture.ref(), false, "", "", "");

            speaker.syncRedstoneState(helper.getLevel(), true);
            helper.assertTrue(speaker.isPlaying(), "LEVEL did not start when powered");
            long previous = speaker.playbackId();
            var original = new AtomicReference<SpeakerPlaybackSession>();
            helper.assertTrue(speaker.deliver(previous, original::set), "Initial delivery failed");
            speaker.syncRedstoneState(helper.getLevel(), false);
            helper.assertTrue(!speaker.isPlaying(), "LEVEL did not stop when power was removed");
            helper.assertTrue(!speaker.beginTransfer(previous, fixture.cache(), original.get().hash(),
                    () -> helper.fail("Stopped transfer sent")), "Stopped transfer was admitted");

            speaker.setRedstoneMode(RedstoneMode.PULSE);
            speaker.syncRedstoneState(helper.getLevel(), true);
            helper.assertTrue(speaker.isPlaying(), "PULSE rising edge did not start playback");
            helper.assertTrue(!speaker.beginTransfer(previous, fixture.cache(), original.get().hash(),
                    () -> helper.fail("Stale transfer sent")), "Old token admitted on retrigger");
            speaker.syncRedstoneState(helper.getLevel(), true);
            helper.assertTrue(speaker.isPlaying(), "Steady PULSE signal retriggered playback");
            speaker.syncRedstoneState(helper.getLevel(), false);
            helper.assertTrue(speaker.isPlaying(), "PULSE falling edge changed playback");
            speaker.syncRedstoneState(helper.getLevel(), true);
            helper.assertTrue(!speaker.isPlaying(), "Second PULSE rising edge did not toggle playback");

            passed(helper, "speakerHonorsLevelAndPulseTransitions");
        } catch (Exception e) {
            helper.fail("Could not verify speaker signal transitions: " + e);
        }
    }

    @GameTest(template = "empty")
    public static void controllerHonorsStopAndRestartRetriggers(GameTestHelper helper) {
        BlockPos controllerPos = new BlockPos(1, 1, 1);
        BlockPos speakerPos = new BlockPos(2, 1, 1);
        helper.setBlock(controllerPos, ABSBlocks.AUDIO_CONTROLLER.get());
        helper.setBlock(speakerPos, ABSBlocks.SPEAKER.get());
        AudioControllerBlockEntity controller = (AudioControllerBlockEntity) helper.getBlockEntity(controllerPos);
        SpeakerBlockEntity speaker = (SpeakerBlockEntity) helper.getBlockEntity(speakerPos);
        UUID owner = UUID.randomUUID();
        controller.initializePersonalOwnership(owner);
        speaker.initializePersonalOwnership(owner);

        try (AudioFixture fixture = createAudioFixture(owner, "controller_retrigger_fixture", 40)) {
            List<BlockPos> targets = List.of(new BlockPos(1, 0, 0));
            Map<Integer, List<String>> queues = Map.of(15, List.of(fixture.ref()));

            controller.applyLoadedConfig("stop-controller", targets, queues,
                    RedstoneMode.PULSE, ControllerRetriggerMode.STOP);
            controller.triggerSignal(helper.getLevel(), 15);
            helper.assertTrue(speaker.isPlaying(), "Controller STOP fixture did not start");
            controller.triggerSignal(helper.getLevel(), 15);
            helper.assertTrue(!speaker.isPlaying(), "STOP retrigger did not stop playback");

            controller.applyLoadedConfig("restart-controller", targets, queues,
                    RedstoneMode.PULSE, ControllerRetriggerMode.RESTART);
            controller.triggerSignal(helper.getLevel(), 15);
            helper.assertTrue(speaker.isPlaying(), "Controller RESTART fixture did not start");
            controller.triggerSignal(helper.getLevel(), 15);
            helper.assertTrue(speaker.isPlaying(), "RESTART retrigger did not restart playback");

            controller.stopPlayback(helper.getLevel());
            passed(helper, "controllerHonorsStopAndRestartRetriggers");
        } catch (Exception e) {
            helper.fail("Could not verify controller retrigger behavior: " + e);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 80)
    public static void deniedSaveAndRevokedSpeakerDoNotReplaceActiveInterval(GameTestHelper helper) throws Exception {
        Path worldRoot = helper.getLevel().getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
        Path config = worldRoot.resolve("serverconfig").resolve(io.github.liquidcatmofu.abs.config.WorldOwnershipConfig.FILE_NAME);
        byte[] previousConfig = Files.exists(config) ? Files.readAllBytes(config) : null;
        Files.createDirectories(config.getParent());
        Files.writeString(config, "[editing]\nallow_edit_others = false\n");
        io.github.liquidcatmofu.abs.config.WorldOwnershipConfig.load(worldRoot);
        try {
            BlockPos pos = new BlockPos(1, 1, 1);
            helper.setBlock(pos, ABSBlocks.SPEAKER.get());
            var speaker = (SpeakerBlockEntity) helper.getBlockEntity(pos);
            UUID owner = UUID.randomUUID();
            UUID other = UUID.randomUUID();
            speaker.initializePersonalOwnership(owner);
            var ownerActor = net.minecraftforge.common.util.FakePlayerFactory.get(helper.getLevel(),
                    new com.mojang.authlib.GameProfile(owner, "ABSOwner"));
            var otherActor = net.minecraftforge.common.util.FakePlayerFactory.get(helper.getLevel(),
                    new com.mojang.authlib.GameProfile(other, "ABSOther"));
            var file = createAudioFixture(owner, "speaker_revocation", 20);
            helper.assertTrue(BlockSettings.speaker(ownerActor, speaker, file.ref(), name -> {
                speaker.setAudioFile(file.ref());
                speaker.setAudioDisplayName(name);
            }), "Owner configuration rejected");
            helper.setBlock(pos.below(), net.minecraft.world.level.block.Blocks.REDSTONE_BLOCK);
            speaker.syncRedstoneState(helper.getLevel(), true);
            helper.assertTrue(speaker.isPlaying(), "Shared track did not start");
            long active = speaker.playbackId();
            var original = new AtomicReference<SpeakerPlaybackSession>();
            helper.assertTrue(speaker.deliver(active, original::set), "Initial synchronization rejected");
            String initialMetadata = Files.readString(file.metadata());
            try (var replacement = createAudioFixture(owner, "replacement", 60)) {
                String next = Files.readString(replacement.metadata())
                        .replace("\"id\":\"replacement\"", "\"id\":\"speaker_revocation\"");
                Files.writeString(file.metadata(), next);
                helper.assertTrue(speaker.deliver(active, session -> {
                    helper.assertTrue(session.equals(original.get()) && session.path().equals(file.cache())
                            && session.durationTicks() == 20 && session.content().equals(file.ref()),
                            "Resync changed pinned playback metadata");
                }), "Replacement removed an otherwise authorized interval");
                Files.writeString(file.metadata(), initialMetadata);
            }
            var before = speaker.saveWithoutMetadata();
            var toml = io.github.liquidcatmofu.abs.config.SpeakerTomlConfig.pathFor(helper.getLevel(),
                    speaker.getBlockPos());
            io.github.liquidcatmofu.abs.config.SpeakerTomlConfig.save(helper.getLevel(), speaker);
            byte[] previousToml = Files.readAllBytes(toml);
            helper.assertTrue(!BlockSettings.speaker(otherActor, speaker, file.ref(), name -> {
                speaker.setAudioFile("changed");
                io.github.liquidcatmofu.abs.config.SpeakerTomlConfig.save(helper.getLevel(), speaker);
            }), "Non-owner save was accepted with allow_edit_others=false");
            helper.assertTrue(before.equals(speaker.saveWithoutMetadata()), "Rejected save mutated NBT");
            helper.assertTrue(java.util.Arrays.equals(previousToml, Files.readAllBytes(toml)),
                    "Rejected save mutated TOML");
            helper.assertTrue(speaker.deliver(active, session -> {}),
                    "Rejected edit invalidated the active interval");
            helper.assertTrue(speaker.playbackId() == active,
                    "Rejected edit replaced the active interval");
            speaker.stopPlaying(helper.getLevel());
            file.close();
            passed(helper, "deniedSaveAndRevokedSpeakerDoNotReplaceActiveInterval");
        } finally {
            if (previousConfig == null) Files.deleteIfExists(config);
            else Files.write(config, previousConfig);
            io.github.liquidcatmofu.abs.config.WorldOwnershipConfig.load(worldRoot);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 80)
    public static void controllerChecksPublicSpeakerAndRechecksSequence(GameTestHelper helper) throws Exception {
        Path worldRoot = helper.getLevel().getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
        Path config = worldRoot.resolve("serverconfig").resolve(io.github.liquidcatmofu.abs.config.WorldOwnershipConfig.FILE_NAME);
        byte[] previousConfig = Files.exists(config) ? Files.readAllBytes(config) : null;
        Files.createDirectories(config.getParent());
        Files.writeString(config, "[editing]\nallow_edit_others = true\n");
        io.github.liquidcatmofu.abs.config.WorldOwnershipConfig.load(worldRoot);
        try {
            BlockPos pos = new BlockPos(1, 1, 1);
            helper.setBlock(pos, ABSBlocks.AUDIO_CONTROLLER.get());
            helper.setBlock(pos.east(), ABSBlocks.SPEAKER.get());
            var controller = (AudioControllerBlockEntity) helper.getBlockEntity(pos);
            var speaker = (SpeakerBlockEntity) helper.getBlockEntity(pos.east());
            UUID owner = UUID.randomUUID();
            UUID author = UUID.randomUUID();
            controller.initializePersonalOwnership(owner);
            speaker.initializeOwnership(WorldObjectOwner.publicOwnership());
            var file = createAudioFixture(owner, "sequence_revocation", 12);
            var sequenceFile = createAudioFixture(author, "sequence_folder", 12);
            String sequenceFolder = sequenceFile.metadata().getParent().getParent().getFileName().toString();
            SequenceStep step = new SequenceStep();
            step.audioRef = file.ref();
            var show = LibrarySequence.create(sequenceFolder, "Show", List.of(step, step), author);
            controller.applyLoadedConfig("check", List.of(new BlockPos(1, 0, 0)),
                    Map.of(15, List.of(LibraryRef.of(sequenceFolder, "sequence", show.id))),
                    RedstoneMode.PULSE, ControllerRetriggerMode.RESTART);
            var player = net.minecraftforge.common.util.FakePlayerFactory.get(helper.getLevel(),
                    new com.mojang.authlib.GameProfile(owner, "ABSQueue"));
            helper.assertTrue(BlockSettings.controller(player, controller, controller.getTargetSpeakerOffsets(),
                    controller.getRedstoneQueues(), () -> {}), "Standard collaborative controller save was denied");
            controller.triggerSignal(helper.getLevel(), 15);
            long interval = speaker.playbackId();
            helper.assertTrue(interval != 0, "Public speaker could not use shared track");
            helper.assertTrue(speaker.deliver(interval, ignored -> {}), "Active interval delivery was denied");

            Files.writeString(config, "[editing]\nallow_edit_others = false\n");
            io.github.liquidcatmofu.abs.config.WorldOwnershipConfig.load(worldRoot);
            var before = controller.saveWithoutMetadata();
            var otherPlayer = net.minecraftforge.common.util.FakePlayerFactory.get(helper.getLevel(),
                    new com.mojang.authlib.GameProfile(author, "ABSAuthor"));
            helper.assertTrue(!BlockSettings.controller(otherPlayer, controller,
                    controller.getTargetSpeakerOffsets(), controller.getRedstoneQueues(),
                    () -> helper.fail("Denied controller commit ran")),
                    "Non-owner controller save was accepted with allow_edit_others=false");
            helper.assertTrue(before.equals(controller.saveWithoutMetadata()),
                    "Denied controller save changed NBT");
            helper.assertTrue(speaker.deliver(interval, ignored -> {}),
                    "Denied edit invalidated the active sequence interval");
            helper.runAfterDelay(40, () -> {
                helper.assertTrue(!speaker.isPlaying(), "Second step did not complete the active sequence");
                try {
                    file.close();
                    sequenceFile.close();
                } catch (Exception failure) {
                    helper.fail(failure.toString());
                }
                passed(helper, "controllerChecksPublicSpeakerAndRechecksSequence");
            });
        } finally {
            if (previousConfig == null) Files.deleteIfExists(config);
            else Files.write(config, previousConfig);
            io.github.liquidcatmofu.abs.config.WorldOwnershipConfig.load(worldRoot);
        }
    }

    private static void passed(GameTestHelper helper, String name) {
        helper.succeed();
        AudioBoundsSystem.LOGGER.info("ABS_GAME_TEST_PASS {}", name);
    }

    private static AudioFixture createAudioFixture(UUID owner, String audioId, int durationTicks) throws Exception {
        var folder = LibraryFolder.root(owner, "GameTest");
        String folderId = folder.id();
        Path dir = Files.createDirectory(ABSLibrary.getRoot().resolve(folderId));
        for (String category : List.of("audio", "tts", "sequences")) Files.createDirectory(dir.resolve(category));
        var jsonFolder = new com.google.gson.GsonBuilder().serializeNulls().create().toJsonTree(folder).getAsJsonObject();
        jsonFolder.addProperty("schemaVersion", 1);
        Files.writeString(dir.resolve("meta.json"), jsonFolder.toString());
        Path metadata = ABSLibrary.getRoot().resolve(folderId).resolve("audio").resolve(audioId + ".json");
        Path cache = ServerAudioCache.getDirectory().resolve(audioId + ".ogg");
        byte[] ogg = minimalOgg(48_000, 48_000L * durationTicks / 20L);
        if (audioId.equals("controller_fixture")) ogg = java.util.Arrays.copyOf(ogg, 8 * 1024 * 1024);
        if (io.github.liquidcatmofu.abs.audio.OggAudioDuration.readDurationTicks(ogg) != durationTicks)
            throw new IllegalArgumentException("Invalid GameTest duration");
        String hash = AudioContent.sha256(ogg);
        Files.createDirectories(metadata.getParent());
        Files.write(cache, ogg);
        String json = "{\"id\":\"" + audioId + "\",\"displayName\":\"GameTest\","
                + "\"cacheFile\":\"" + cache.getFileName() + "\",\"contentHash\":\""
                + hash + "\",\"durationTicks\":" + durationTicks
                + ",\"playbackVerification\":\"v1:" + ogg.length + ":" + Files.getLastModifiedTime(cache).toMillis()
                + ":" + hash + ":" + durationTicks + ":" + cache.getFileName() + "\"}";
        Files.writeString(metadata, json, StandardCharsets.UTF_8);
        return new AudioFixture("lib:" + folderId + "/audio/" + audioId, metadata, cache);
    }

    private record AudioFixture(String ref, Path metadata, Path cache) implements AutoCloseable {
        @Override
        public void close() throws Exception {
            Files.deleteIfExists(metadata);
            Files.deleteIfExists(cache);
        }
    }

    private static byte[] minimalOgg(int sampleRate, long granulePosition) {
        byte[] page = new byte[44];
        page[0] = 'O'; page[1] = 'g'; page[2] = 'g'; page[3] = 'S';
        writeLittleEndian(page, 6, granulePosition, Long.BYTES);
        page[26] = 1;
        page[27] = 16;
        page[28] = 1;
        byte[] vorbis = "vorbis".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(vorbis, 0, page, 29, vorbis.length);
        writeLittleEndian(page, 40, sampleRate, Integer.BYTES);
        return page;
    }

    private static void writeLittleEndian(byte[] data, int offset, long value, int bytes) {
        for (int i = 0; i < bytes; i++) data[offset + i] = (byte) (value >>> (i * 8));
    }
}
