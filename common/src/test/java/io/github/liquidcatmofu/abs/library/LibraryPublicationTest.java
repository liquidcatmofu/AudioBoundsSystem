package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.*;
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
import static org.junit.jupiter.api.Assertions.*;

class LibraryPublicationTest {
    @TempDir Path world;
    private final UUID owner = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final OrganizationId org = new OrganizationId("rail");
    private final SpeechActorRef op = SpeechActorRef.player(owner);
    private final DefaultSpeechAuthorizationService service = new DefaultSpeechAuthorizationService();
    private OrganizationManagement management;
    private LibraryFolder folder;
    private LibraryAccess actor;
    private LibraryAccess admin;
    private static final byte[] OGG = {'O', 'g', 'g', 'S', 1};

    @BeforeEach void start() throws Exception {
        ABSLibrary.init(world);
        ServerAudioCache.init(world);
        ManagementState.resetForTests(Clock.systemUTC());
        ManagementState.init(world);
        SpeechAuthorizationServiceRegistry.set(service);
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
        SpeechAuthorizationServiceRegistry.clear(service);
        ManagementState.resetForTests(Clock.systemUTC());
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
