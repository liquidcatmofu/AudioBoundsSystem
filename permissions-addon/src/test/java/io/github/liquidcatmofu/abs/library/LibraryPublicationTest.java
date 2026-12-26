package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.*;
import io.github.liquidcatmofu.abs.permissions.PermissionsTestSupport;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;
import io.github.liquidcatmofu.abs.ttsbridge.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static io.github.liquidcatmofu.abs.library.FolderAccess.Permission.*;
import static io.github.liquidcatmofu.abs.audio.OggFixture.ogg;
import static org.junit.jupiter.api.Assertions.*;

class LibraryPublicationTest {
    @TempDir Path world;
    private final UUID owner = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final OrganizationId org = new OrganizationId("rail");
    private final SpeechActorRef op = SpeechActorRef.player(owner);
    private SpeechAuthorizationService service;
    private OrganizationManagement management;
    private LibraryFolder folder;
    private LibraryAccess actor;
    private LibraryAccess admin;
    private static final byte[] OGG = ogg(1);

    @BeforeEach void start() throws Exception {
        ABSLibrary.init(world);
        ServerAudioCache.init(world);
        ManagementState.resetForTests(Clock.systemUTC());
        ManagementState.init(world);
        service = PermissionsTestSupport.installDetailed();
        management = SpeechAuthorizationServiceRegistry.management().organizations();
        management.create(op, true, org, "Rail");
        management.setMembership(op, true, org, member, Set.of(OrganizationRole.VIEWER), Instant.now());
        var root = ABSLibrary.ensureRoot(owner, "Owner");
        var child = ABSLibrary.createSubFolder(root, "Shared");
        folder = ABSLibrary.saveFolder(new LibraryFolder(child.id(), child.displayName(), root.id(),
                owner, "Owner", org, 7, child.revision()));
        actor = new LibraryAccess(member, () -> false);
        admin = new LibraryAccess(owner, () -> false);
    }

    @AfterEach void stop() {
        PermissionsTestSupport.clearRegistry();
        ManagementState.resetForTests(Clock.systemUTC());
    }

    private String playable() throws Exception {
        var entry = upload((path, ext) -> OGG);
        return LibraryRef.of(folder.id(), "audio", entry.id);
    }

    private BlockLibrary.Media resolve(String ref, WorldObjectOwner subject) {
        return BlockLibrary.locked(null, false, check -> check.audio(ref, subject));
    }

    @Test void setterAndCurrentBlockAreIndependentChecks() throws Exception {
        String ref = playable();
        var personal = WorldObjectOwner.personal(owner);
        var stranger = UUID.randomUUID();
        var unrelated = WorldObjectOwner.personal(stranger);
        assertNotNull(resolve(ref, personal));
        assertNotNull(BlockLibrary.locked(member, false, check -> check.audio(ref, personal)));
        assertThrows(LibraryAccess.Denied.class, () ->
                BlockLibrary.locked(stranger, false, check -> check.audio(ref, personal)));
        assertThrows(LibraryAccess.Denied.class, () ->
                BlockLibrary.locked(stranger, true, check -> check.audio(ref, unrelated)));
        assertThrows(LibraryAccess.Denied.class, () ->
                BlockLibrary.locked(owner, false, check -> check.audio(ref, WorldObjectOwner.publicOwnership())));
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, null));
        assertNotNull(resolve(ref, WorldObjectOwner.personal(member)));
        var cached = resolve(ref, personal).path();
        change(Change.LEAVE);
        assertTrue(Files.exists(cached));
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, WorldObjectOwner.personal(member)));
        assertNotNull(resolve(ref, personal));
    }

    @Test void oversizedOrUnrepresentableAudioCannotBeRegistered() throws Exception {
        byte[] large = java.util.Arrays.copyOf(OGG, io.github.liquidcatmofu.abs.server.AudioTransferService.MAX_AUDIO_BYTES + 1);
        assertThrows(IOException.class, () -> upload((path, ext) -> large));
        byte[] overflow = OGG.clone();
        java.nio.ByteBuffer.wrap(overflow).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(6, Long.MAX_VALUE);
        assertThrows(IOException.class, () -> upload((path, ext) -> overflow));
        assertTrue(LibraryAudio.list(folder.id()).isEmpty());
        try (var files = Files.list(ServerAudioCache.getDirectory())) {
            assertEquals(0, files.count());
        }
    }

    @Test void onlyVerifiedGenerationsCanStart() throws Exception {
        var subject = WorldObjectOwner.personal(owner);
        var entry = upload((path, ext) -> OGG);
        var ref = LibraryRef.of(folder.id(), "audio", entry.id);
        assertEquals(20L, resolve(ref, subject).durationTicks());
        Path metadata = ABSLibrary.getRoot().resolve(folder.id()).resolve("audio").resolve(entry.id + ".json");
        var original = com.google.gson.JsonParser.parseString(Files.readString(metadata)).getAsJsonObject();
        for (var key : List.of("durationTicks", "contentHash", "playbackVerification")) {
            var changed = original.deepCopy();
            changed.remove(key);
            Files.writeString(metadata, changed.toString());
            assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, subject));
        }
        for (long ticks : List.of(0L, -1L, 21L, Long.MAX_VALUE)) {
            var changed = original.deepCopy();
            changed.addProperty("durationTicks", ticks);
            Files.writeString(metadata, changed.toString());
            assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, subject));
        }
        var changed = original.deepCopy();
        changed.addProperty("contentHash", "a".repeat(64));
        Files.writeString(metadata, changed.toString());
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, subject));
        Files.writeString(metadata, original.toString());
        Files.write(resolve(ref, subject).path(), java.util.Arrays.copyOf(OGG, 12));
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, subject));
        int count = LibraryAudio.list(folder.id()).size();
        assertThrows(IOException.class, () -> upload((path, ext) -> java.util.Arrays.copyOf(OGG, 4)));
        assertEquals(count, LibraryAudio.list(folder.id()).size());
    }

    @Test void organizationExecutionDoesNotBorrowOthersAndArchiveRetainsRead() throws Exception {
        String ref = playable();
        var company = WorldObjectOwner.organization(org);
        var second = new OrganizationId("other");
        management.create(op, true, second, "Other");
        var different = WorldObjectOwner.organization(second);
        assertNotNull(resolve(ref, company));
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, different));
        assertEquals(FolderAccess.DENIED, FolderAccess.execution(folder, company, null));
        assertEquals(FolderAccess.DENIED, FolderAccess.execution(folder, WorldObjectOwner.publicOwnership(), null));
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, WorldObjectOwner.organization(new OrganizationId("unknown"))));
        change(Change.ARCHIVE);
        assertNotNull(resolve(ref, company));
        assertNotNull(resolve(ref, WorldObjectOwner.personal(member)));
        admin.configure(folder.id(), folder.revision(), 8, false, false);
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, company));
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, WorldObjectOwner.personal(member)));
        assertNotNull(resolve(ref, different));
        assertNotNull(resolve(ref, WorldObjectOwner.publicOwnership()));
    }

    @Test void snapshotsCannotSurviveMembershipOrFolderChanges() throws Exception {
        var before = actor.viewForRead();
        assertTrue(before.readable(folder.id()));
        change(Change.LEAVE);
        assertFalse(before.readable(folder.id()));
        var departed = actor.viewForRead();
        admin.configure(folder.id(), folder.revision(), 8, false, false);
        assertFalse(departed.readable(folder.id()));
        assertTrue(actor.viewForRead().readable(folder.id()));
    }

    @Test void sequenceAndEveryTargetMustAuthorizeTheActualStep() throws Exception {
        String ref = playable();
        var step = new SequenceStep();
        step.audioRef = ref;
        var sequence = LibrarySequence.create(folder.parentId(), "Show", List.of(step), owner);
        String show = LibraryRef.of(folder.parentId(), "sequence", sequence.id);
        var personal = WorldObjectOwner.personal(owner);
        var publicSpeaker = WorldObjectOwner.publicOwnership();
        var track = new BlockLibrary.Track(ref, show, 0);
        assertThrows(LibraryAccess.Denied.class, () -> BlockLibrary.locked(owner, true, check ->
                check.expand(show, personal, List.of(publicSpeaker))));
        admin.configure(folder.id(), folder.revision(), 9, false, false);
        assertNotNull(BlockLibrary.locked(owner, false, check -> check.expand(show, personal, List.of(publicSpeaker))));
        assertNotNull(BlockLibrary.locked(null, false, check -> check.resolve(track, personal, publicSpeaker)));
        assertThrows(LibraryAccess.Denied.class, () -> BlockLibrary.locked(null, false, check ->
                check.resolve(track, personal, WorldObjectOwner.personal(member))));
        var orgOwner = WorldObjectOwner.organization(org);
        assertThrows(LibraryAccess.Denied.class, () -> BlockLibrary.locked(owner, true, check ->
                check.expand(show, orgOwner, List.of(orgOwner))));
        var missing = new SequenceStep();
        missing.audioRef = LibraryRef.of(folder.id(), "audio", "missing");
        LibrarySequence.update(folder.parentId(), sequence.id, "Show", List.of(missing, step));
        assertThrows(LibraryAccess.Denied.class, () -> BlockLibrary.locked(null, false, check ->
                check.resolve(track, personal, publicSpeaker)));
        assertThrows(LibraryAccess.Denied.class, () -> BlockLibrary.locked(owner, true, check ->
                check.expand(show, personal, List.of(personal))));
        LibrarySequence.update(folder.parentId(), sequence.id, "Show", List.of(step));
        admin.configure(folder.id(), folder.revision() + 1, 0, false, false);
        assertThrows(LibraryAccess.Denied.class, () -> BlockLibrary.locked(null, false, check ->
                check.resolve(track, personal, publicSpeaker)));
    }

    @Test void staticTtsResynthesisKeepsTheOldGenerationUntilNewAccessIsAuthorized() throws Exception {
        TTSBridge bridge = new TTSBridge() {
            public boolean isAvailable() { return true; }
            public List<TTSEngine> listEngines() { return List.of(); }
            public byte[] synthesize(TTSSynthesisRequest request) {
                return request.text.equals("broken") ? java.util.Arrays.copyOf(OGG, 4) : ogg(request.text.length());
            }
        };
        var request = new TTSSynthesisRequest();
        request.text = "first";
        var ticket = admin.begin(folder.id(), WRITE);
        var entry = LibraryTts.synthesize(admin, ticket, null, "First", request, "", bridge).entry();
        var subject = WorldObjectOwner.organization(org);
        String ref = LibraryRef.of(folder.id(), "tts", entry.id);
        var first = resolve(ref, subject);
        request.text = "broken";
        for (String id : new String[] {null, entry.id}) {
            assertThrows(IOException.class, () -> LibraryTts.synthesize(admin, ticket, id, "Broken", request, "", bridge));
            assertEquals(1, LibraryTts.list(folder.id()).size());
            assertEquals(first, resolve(ref, subject));
            assertEquals("first", LibraryTts.load(folder.id(), entry.id).orElseThrow().text);
            assertArrayEquals(ogg(5), Files.readAllBytes(first.path()));
        }
        request.text = "second";
        LibraryTts.synthesize(admin, ticket, entry.id, "Second", request, "", bridge);
        var second = resolve(ref, subject);
        assertNotEquals(first.path(), second.path());
        assertNotEquals(first.hash(), second.hash());
        assertArrayEquals(ogg(5), Files.readAllBytes(first.path()));
        change(Change.REVOKE);
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, subject));
    }

    @Test void ownerTransferFencesPlaybackEvenWhenTheAudioIsCached() throws Exception {
        String ref = playable();
        var ownerBlock = WorldObjectOwner.personal(owner);
        var cached = resolve(ref, ownerBlock).path();
        var operator = new LibraryChanges(new LibraryAccess(member, () -> true), x -> true, x -> "New",
                Clock.systemUTC(), stage -> {
                    if (stage == LibraryChanges.Stage.AFTER_DECISION) throw new IOException("interrupted");
                });
        var next = UUID.randomUUID();
        assertEquals("PENDING", operator.overrideOwner(folder.id(), folder.revision(), next, "test").status());
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, ownerBlock));
        LibraryChanges.recover();
        assertTrue(Files.exists(cached));
        assertThrows(LibraryAccess.Denied.class, () -> resolve(ref, ownerBlock));
        assertEquals(cached, resolve(ref, WorldObjectOwner.personal(next)).path());
        assertEquals(SpeechActorType.SYSTEM, ManagementState.snapshot().auditEvents().get(
                ManagementState.snapshot().auditEvents().size() - 1).actor().type());
    }

    enum Change { LEAVE, ARCHIVE, REVOKE, DELETE, SAME_BITS_NEW_REVISION }

    private Class<? extends RuntimeException> expectedFailure(Change change) {
        return change == Change.SAME_BITS_NEW_REVISION ? LibraryAccess.Conflict.class : LibraryAccess.Denied.class;
    }

    private void change(Change action) throws IOException {
        switch (action) {
            case LEAVE -> management.removeMembership(op, true, org, member, Instant.now(), "test");
            case ARCHIVE -> management.archive(op, true, org, "test");
            case REVOKE -> admin.configure(folder.id(), folder.revision(), 0, false, false);
            case DELETE -> admin.deleteEmptyFolder(admin.planDeletion(folder.id()));
            case SAME_BITS_NEW_REVISION -> ABSLibrary.rename(folder, "Changed");
        }
    }

    private byte[] during(Change action) throws IOException {
        assertFalse(Thread.holdsLock(ManagementState.class));
        assertFalse(Thread.holdsLock(ABSLibrary.class));
        change(action);
        return OGG;
    }

    @ParameterizedTest @EnumSource(Change.class)
    void conversionCannotPublishAcross(Change action) throws Exception {
        assertThrows(expectedFailure(action),
                () -> upload((src, ext) -> during(action)));
        assertUnpublished(action);
    }

    private AudioEntry upload(LibraryAudio.Converter converter) throws Exception {
        return LibraryAudio.importAudio(actor, folder.id(), new ByteArrayInputStream(OGG), 100, "tone.wav", converter);
    }

    @ParameterizedTest @EnumSource(Change.class)
    void synthesisCannotPublishAcross(Change action) throws Exception {
        TTSSynthesisRequest req = new TTSSynthesisRequest();
        req.text = "announcement";
        var ticket = actor.begin(folder.id(), WRITE);
        TTSBridge bridge = new TTSBridge() {
            public boolean isAvailable() { return true; }
            public List<TTSEngine> listEngines() { return List.of(); }
            public byte[] synthesize(TTSSynthesisRequest request) throws IOException { return during(action); }
        };
        assertThrows(expectedFailure(action),
                () -> LibraryTts.synthesize(actor, ticket, null, "Announcement", req, "", bridge));
        assertUnpublished(action);
    }

    private void assertUnpublished(Change action) throws Exception {
        Path dir = ABSLibrary.getRoot().resolve(folder.id());
        if (action == Change.DELETE) assertFalse(Files.exists(dir));
        else for (String category : List.of("audio", "tts")) {
            try (var entries = Files.list(dir.resolve(category))) { assertEquals(0, entries.count()); }
        }
        try (var entries = Files.list(ServerAudioCache.getDirectory())) { assertEquals(0, entries.count()); }
    }

    @Test void successfulUploadPublishesOnlyAfterTheConverterReturns() throws Exception {
        AudioEntry entry = upload((src, ext) -> {
            assertEquals("wav", ext);
            assertTrue(LibraryAudio.list(folder.id()).isEmpty());
            return OGG;
        });
        assertEquals(entry.id, LibraryAudio.list(folder.id()).get(0).id);
        assertArrayEquals(OGG, Files.readAllBytes(LibraryAudio.cacheFilePath(entry).orElseThrow()));
        assertEquals(owner, ABSLibrary.readFolder(folder.id()).ownerUuid());
    }

    @Test void concurrentDepartureWaitsForPublicationAndDeniesNextWrite() throws Exception {
        var ticket = actor.begin(folder.id(), WRITE);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        CountDownLatch started = new CountDownLatch(1);
        try {
            var departure = actor.publish(ticket, view -> {
                var result = worker.submit(() -> {
                    started.countDown();
                    change(Change.LEAVE);
                    return true;
                });
                try {
                    assertTrue(started.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException(interrupted);
                }
                assertFalse(result.isDone());
                ABSLibrary.rename(folder, "Published first");
                return result;
            });
            assertTrue(departure.get(5, TimeUnit.SECONDS));
            assertEquals("Published first", ABSLibrary.readFolder(folder.id()).displayName());
            assertThrows(LibraryAccess.Denied.class, () -> actor.begin(folder.id(), WRITE));
        } finally {
            worker.shutdownNow();
        }
    }

    @Test void commitUsesBothMutationMonitors() throws Exception {
        var ticket = actor.begin(folder.id(), WRITE);
        actor.publish(ticket, v -> {
            assertTrue(Thread.holdsLock(ManagementState.class));
            assertTrue(Thread.holdsLock(ABSLibrary.class));
            return null;
        });
    }

    @Test void staleSubtreeAndUnauthorizedDescendantsNeverStartDeletion() throws Exception {
        var plan = actor.planDeletion(folder.id());
        var child = ABSLibrary.createSubFolder(folder, "Independent");
        assertThrows(LibraryAccess.Conflict.class, () -> actor.deleteEmptyFolder(plan));
        var both = actor.planDeletion(folder.id());
        assertEquals(2, both.revisions().size());
        assertThrows(LibraryAccess.NonEmpty.class, () -> actor.deleteEmptyFolder(both));
        var renamed = ABSLibrary.rename(child, "New");
        assertThrows(LibraryAccess.Conflict.class, () -> actor.deleteEmptyFolder(both));
        admin.configure(child.id(), renamed.revision(), 0, false, false);
        assertThrows(LibraryAccess.Denied.class, () -> actor.planDeletion(folder.id()));
        assertThrows(LibraryAccess.Denied.class, () -> actor.deleteEmptyFolder(both));
        assertTrue(ABSLibrary.loadFolder(folder.id()).isPresent());
        assertTrue(ABSLibrary.loadFolder(child.id()).isPresent());
        assertThrows(LibraryAccess.Denied.class, () -> admin.planDeletion(folder.parentId()));
    }

    @Test void malformedAncestorsCannotLoopOrExposeDescendants() throws Exception {
        assertEquals(1, actor.list().size());
        assertNull(actor.list().get(0).parentId());
        var root = ABSLibrary.readFolder(folder.parentId());
        Path meta = ABSLibrary.getRoot().resolve(root.id()).resolve("meta.json");
        LibraryFolderMetadata.write(meta, new LibraryFolder(root.id(), "Cycle", folder.id(), owner,
                "Owner", null, 63, 1));
        assertTrue(actor.list().isEmpty());
        assertThrows(LibraryAccess.Denied.class, () -> actor.begin(folder.id(), READ));
        Files.writeString(meta, "{");
        assertTrue(actor.list().isEmpty());
        Files.delete(meta);
        assertThrows(LibraryAccess.Denied.class, () -> actor.begin(folder.id(), CONFIGURE));
    }
}
