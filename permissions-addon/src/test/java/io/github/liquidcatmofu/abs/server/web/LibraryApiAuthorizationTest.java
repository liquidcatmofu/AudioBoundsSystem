package io.github.liquidcatmofu.abs.server.web;

import com.google.gson.JsonParser;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.permissions.PermissionsTestSupport;
import io.github.liquidcatmofu.abs.library.*;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;
import io.github.liquidcatmofu.abs.ttsbridge.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class LibraryApiAuthorizationTest {
    @TempDir Path world;
    private final UUID owner = UUID.randomUUID();
    private final UUID guest = UUID.randomUUID();
    private final LibraryApiHandler api = new LibraryApiHandler(id -> new LibraryApiHandler.Identity("Player", false));
    private String root;
    private String child;
    private UUID guestSession;
    private UUID ownerSession;
    private TTSBridge previous;

    @BeforeEach void init() throws Exception {
        WebSessionStore.clear();
        ownerSession = WebSessionStore.createSession(owner);
        guestSession = WebSessionStore.createSession(guest);
        ABSLibrary.init(world);
        ServerAudioCache.init(world);
        PermissionsTestSupport.installDetailed();
        var folder = ABSLibrary.ensureRoot(owner, "PrivateParent");
        root = folder.id();
        child = ABSLibrary.createSubFolder(folder, "VisibleChild").id();
        ABSLibrary.createSubFolder(folder, "PrivateSibling");
        previous = TTSBridgeRegistry.get();
        TTSBridgeRegistry.set(new TTSBridge() {
            public boolean isAvailable() { return true; }
            public List<TTSEngine> listEngines() { return List.of(); }
            public byte[] synthesize(TTSSynthesisRequest request) { return io.github.liquidcatmofu.abs.audio.OggFixture.ogg(1); }
        });
    }

    @AfterEach void stop() {
        PermissionsTestSupport.clearRegistry();
        TTSBridgeRegistry.set(previous);
        WebSessionStore.clear();
    }

    private MemoryHttpExchange request(UUID session, String method, String path, String body) {
        var exchange = new MemoryHttpExchange(method, URI.create("/api/library" + path),
                body.getBytes(StandardCharsets.UTF_8));
        exchange.getRequestHeaders().set("Cookie", WebAuthHelper.sessionCookieHeader(session));
        exchange.getRequestHeaders().set(WebAuthHelper.CSRF_HEADER, "1");
        return exchange;
    }

    private String call(UUID session, String method, String path, String body, int status) throws Exception {
        var exchange = request(session, method, path, body);
        api.handle(exchange);
        String result = new String(exchange.responseBytes(), StandardCharsets.UTF_8);
        assertEquals(status, exchange.getResponseCode(), result);
        return result;
    }

    private String configure(UUID session, String id, long revision, String others, String extra, int status)
            throws Exception {
        return call(session, "PATCH", "/" + id + "/permissions",
                "{\"revision\":" + revision + ",\"organization\":[],\"others\":[" + others + "]" + extra + "}", status);
    }

    private String tts(String text) {
        return "{\"engineId\":\"voicevox\",\"speakerId\":\"2\",\"text\":\"" + text + "\"}";
    }

    private static String id(String json) {
        return JsonParser.parseString(json).getAsJsonObject().get("id").getAsString();
    }

    @Test void authenticatedTransferRejectsSpoofedClaimsAndNeverReturnsContent() throws Exception {
        ManagementState.open(world);
        try {
            String base = "/" + child + "/changes";
            call(ownerSession, "POST", "/" + child + "/tts", tts("hidden"), 201);
            String proposal = "{\"kind\":\"TRANSFER\",\"revision\":0,\"minutes\":5,\"target\":\"" + guest + "\"}";
            call(ownerSession, "POST", base, proposal.replace("}", ",\"operator\":true}"), 400);
            call(guestSession, "POST", base, proposal, 404);
            call(ownerSession, "POST", base, "{\"kind\":\"RECOVERY\",\"revision\":0,\"reason\":\"x\",\"target\":\"" + guest + "\"}", 404);
            String created = call(ownerSession, "POST", base, proposal, 200);
            String path = base + "/" + JsonParser.parseString(created).getAsJsonObject().get("request").getAsString();
            call(WebSessionStore.createSession(UUID.randomUUID()), "GET", path, "", 404);
            String detail = call(guestSession, "GET", path, "", 200);
            for (String forbidden : List.of(root, "parentId", "hidden", "displayName", "VisibleChild", "permissionBits"))
                assertFalse(detail.contains(forbidden));
            call(guestSession, "POST", path + "/approve", "{\"approvals\":[]}", 400);
            call(guestSession, "POST", path + "/approve", "{}", 200);
            call(guestSession, "POST", path + "/approve", "{}", 409);
            call(ownerSession, "POST", path + "/commit", "{}", 404);
            call(ownerSession, "POST", path + "/approve", "{}", 200);
            call(guestSession, "POST", path + "/commit", "{}", 404);
            assertTrue(call(ownerSession, "POST", path + "/commit", "{}", 200).contains("COMPLETE"));
            assertTrue(call(ownerSession, "GET", path, "", 200).contains("COMPLETE"));
            call(ownerSession, "GET", "/" + child, "", 404);
            assertTrue(call(guestSession, "GET", "/" + child, "", 200).contains("VisibleChild"));
        } finally {
            ManagementState.resetForTests(java.time.Clock.systemUTC());
        }
    }

    @Test void incompleteScanDoesNotHideReadableChildrenOrCreateRoots() throws Exception {
        configure(ownerSession, child, 0, "\"READ\"", "", 200);
        Path invalid = Files.createDirectory(ABSLibrary.getRoot().resolve("bad"));
        Files.writeString(invalid.resolve("meta.json"), "{}");
        assertTrue(call(guestSession, "GET", "", "", 200).contains("VisibleChild"));
        assertEquals("{}", Files.readString(invalid.resolve("meta.json")));
        try (var dirs = Files.list(ABSLibrary.getRoot())) {
            assertEquals(4, dirs.count());
        }
    }

    @Test void normalHandlerChecksSessionAndCsrf() throws Exception {
        var exchange = request(ownerSession, "GET", "", "");
        api.handle(exchange);
        assertEquals(200, exchange.getResponseCode());
        assertFalse(ABSLibrary.listAccessible(owner, true).isEmpty());
        exchange = request(ownerSession, "PATCH", "/" + child, "{\"displayName\":\"wrong\"}");
        exchange.getRequestHeaders().remove(WebAuthHelper.CSRF_HEADER);
        api.handle(exchange);
        assertEquals(403, exchange.getResponseCode());
        WebSessionStore.invalidate(ownerSession);
        call(ownerSession, "GET", "", "", 401);
    }

    @Test void visibleChildDoesNotRevealParentAndDirectReferencesRequireRead() throws Exception {
        String entry = id(call(ownerSession, "POST", "/" + child + "/tts", tts("private"), 201));
        String path = "/" + child + "/tts/" + entry;
        String ref = LibraryRef.of(child, "tts", entry);
        LibraryAccess actor = new LibraryAccess(guest, () -> false);
        assertThrows(LibraryAccess.Denied.class, () -> actor.viewForRead().displayName(ref));
        for (String suffix : List.of("/" + child, "/" + child + "/tts", path, path + "/preview")) {
            assertEquals(call(guestSession, "GET", "/unknown", "", 404), call(guestSession, "GET", suffix, "", 404));
        }
        configure(ownerSession, child, 0, "\"READ\"", "", 200);
        String list = call(guestSession, "GET", "", "", 200);
        String direct = call(guestSession, "GET", "/" + child, "", 200);
        for (String result : List.of(list, direct)) {
            assertTrue(result.contains("VisibleChild"));
            assertFalse(result.contains("PrivateParent"));
            assertFalse(result.contains(root));
            assertFalse(result.contains("PrivateSibling"));
            assertTrue(result.contains("\"parentId\":null"));
            assertFalse(result.contains("permissionBits"));
        }
        assertEquals("private", actor.viewForRead().displayName(ref));
        assertTrue(call(guestSession, "GET", path, "", 200).contains("private"));
        assertTrue(call(guestSession, "GET", path + "/preview", "", 200).startsWith("OggS"));
        call(guestSession, "DELETE", path, "", 404);
        call(guestSession, "POST", "/" + child + "/tts", tts("forbidden"), 404);
    }

    @Test void writeOnlyNeverReturnsStoredMetadataEvenForDuplicateSynthesis() throws Exception {
        String folder = "/" + child;
        String entry = id(call(ownerSession, "POST", folder + "/tts", tts("secret"), 201));
        call(ownerSession, "POST", folder + "/tts", tts("secret"), 200);
        configure(ownerSession, child, 0, "\"WRITE\"", "", 200);
        String ack = "{\"ok\":true}";
        assertEquals(ack, call(guestSession, "POST", folder + "/tts", tts("secret"), 201));
        assertEquals(ack, call(guestSession, "POST", folder + "/tts", tts("new"), 201));
        assertEquals(ack, call(guestSession, "PATCH", folder + "/tts/" + entry, tts("changed"), 200));
        assertEquals(ack, call(guestSession, "PATCH", folder, "{\"displayName\":\"Updated\"}", 200));
        assertEquals(ack, call(guestSession, "POST", "", "{\"parentId\":\"" + child + "\",\"displayName\":\"Sub\"}", 201));
        call(guestSession, "POST", "", "{\"parentId\":\"" + child + "\",\"displayName\":\"Sub\",\"ownerUuid\":\"x\"}", 400);
        call(guestSession, "GET", folder, "", 404);
        assertEquals("changed", LibraryTts.load(child, entry).orElseThrow().text);
        assertEquals(2, LibraryTts.list(child).size());
        assertEquals(owner, ABSLibrary.loadFolder(child).orElseThrow().ownerUuid());
    }

    @Test void sequencePermissionsFollowEachTargetIncludingOnRename() throws Exception {
        String entry = id(call(ownerSession, "POST", "/" + root + "/tts", tts("private"), 201));
        String body = "{\"displayName\":\"Show\",\"steps\":[{\"audioRef\":\"lib:" + root + "/tts/" + entry + "\"}]}";
        String path = "/" + child + "/sequences";
        configure(ownerSession, child, 0, "\"WRITE\"", "", 200);
        call(guestSession, "POST", path, body, 404);
        configure(ownerSession, root, 0, "\"READ\"", "", 200);
        assertEquals("{\"ok\":true}", call(guestSession, "POST", path, body, 201));
        String sequence = LibrarySequence.list(child).get(0).id;
        assertEquals("{\"ok\":true}", call(guestSession, "PATCH", path + "/" + sequence, body, 200));
        configure(ownerSession, root, 1, "", "", 200);
        configure(ownerSession, child, 1, "\"READ\",\"WRITE\"", "", 200);
        call(guestSession, "PATCH", path + "/" + sequence, "{\"displayName\":\"Changed\"}", 404);
        call(guestSession, "GET", path + "/" + sequence, "", 404);
        assertEquals("[]", call(guestSession, "GET", path, "", 200));
        assertEquals("Show", LibrarySequence.load(child, sequence).orElseThrow().displayName);
    }

    @Test void previewVerifiesActualGenerationWithoutRepairingCorruption() throws Exception {
        String entry = id(call(ownerSession, "POST", "/" + child + "/tts", tts("preview"), 201));
        var path = LibraryTts.cacheFilePath(LibraryTts.load(child, entry).orElseThrow()).orElseThrow();
        var modified = Files.getLastModifiedTime(path);
        byte[] changed = Files.readAllBytes(path);
        changed[8] ^= 1;
        Files.write(path, changed);
        Files.setLastModifiedTime(path, modified);
        call(ownerSession, "GET", "/" + child + "/tts/" + entry + "/preview", "", 404);
        assertArrayEquals(changed, Files.readAllBytes(path));
    }

    @Test void audioPreviewRenameAndDeletionUseIndependentPermissions() throws Exception {
        Path metadata = ABSLibrary.getRoot().resolve(child).resolve("audio/tone.json");
        Files.writeString(metadata, "{\"id\":\"tone\",\"displayName\":\"Hidden\",\"cacheFile\":\"tone.ogg\"}");
        Path cache = ServerAudioCache.getDirectory().resolve("tone.ogg");
        Files.writeString(cache, "OggS");
        String path = "/" + child + "/audio/tone";
        configure(ownerSession, child, 0, "\"WRITE\"", "", 200);
        call(guestSession, "GET", path + "/preview", "", 404);
        assertEquals("{\"ok\":true}", call(guestSession, "PATCH", path, "{\"displayName\":\"New\"}", 200));
        call(guestSession, "DELETE", path, "", 404);
        configure(ownerSession, child, 1, "\"READ\"", "", 200);
        assertTrue(call(guestSession, "GET", path, "", 200).contains("New"));
        // A valid READ does not make an unstamped file playable.
        call(guestSession, "GET", path + "/preview", "", 404);
        call(ownerSession, "GET", path + "/preview", "", 404);
        call(guestSession, "PATCH", path, "{\"displayName\":\"Denied\"}", 404);
        configure(ownerSession, child, 2, "\"CONFIGURE\"", ",\"confirmOthersConfigure\":true", 200);
        call(guestSession, "DELETE", "/" + child, "{\"revision\":3}", 409);
        call(guestSession, "DELETE", path, "", 200);
        assertFalse(Files.exists(metadata));
        assertEquals("OggS", Files.readString(cache));
    }

    @Test void configureOnlyReadsOnlyThePermissionProjectionForAKnownId() throws Exception {
        String path = "/" + child + "/permissions";
        call(ownerSession, "POST", "/" + child + "/tts", tts("secret"), 201);
        configure(ownerSession, child, 0, "\"WRITE\"", "", 200);
        call(guestSession, "GET", path, "", 404);
        configure(ownerSession, child, 1, "\"CONFIGURE\"", ",\"confirmOthersConfigure\":true", 200);
        var json = JsonParser.parseString(call(guestSession, "GET", path, "", 200)).getAsJsonObject();
        assertEquals(Set.of("revision", "organization", "others", "permissions", "accessClass"), json.keySet());
        assertEquals("OTHERS", json.get("accessClass").getAsString());
        assertEquals("[]", json.get("organization").toString());
        assertEquals("[\"CONFIGURE\"]", json.get("others").toString());
        assertEquals(json.get("others"), json.get("permissions"));
        assertFalse(call(guestSession, "GET", "", "", 200).contains(child));
        for (String suffix : List.of("", "/audio", "/sequences", "/tts", "/permissions/extra"))
            call(guestSession, "GET", "/" + child + suffix, "", 404);
        configure(guestSession, child, json.get("revision").getAsLong(), "\"READ\"", ",\"confirmSelfLoss\":true", 200);
        call(guestSession, "GET", path, "", 404);
    }

    @Test void cleanupFailureAfterUnregisterDoesNotReportFailedDeletion() throws Exception {
        Path dir = ABSLibrary.getRoot().resolve(child).resolve("audio");
        Path metadata = Files.writeString(dir.resolve("tone.json"), "{\"id\":\"tone\",\"srcFile\":\"tone.src.wav\"}");
        Path source = Files.writeString(dir.resolve("tone.src.wav"), "original");
        AtomicBoolean attempted = new AtomicBoolean();
        var failing = new LibraryApiHandler(id -> new LibraryApiHandler.Identity("Player", false), path -> {
            assertEquals(source, path);
            assertFalse(Thread.holdsLock(ManagementState.class));
            assertFalse(Thread.holdsLock(ABSLibrary.class));
            assertFalse(Files.exists(metadata));
            attempted.set(true);
            throw new IOException("injected cleanup failure");
        });
        String path = "/" + child + "/audio/tone";
        var exchange = request(ownerSession, "DELETE", path, "");
        failing.handle(exchange);
        assertTrue(attempted.get());
        assertEquals(200, exchange.getResponseCode());
        assertEquals("{\"deleted\":true}", new String(exchange.responseBytes(), StandardCharsets.UTF_8));
        ABSLibrary.init(world);
        assertTrue(LibraryAudio.load(child, "tone").isEmpty());
        call(ownerSession, "DELETE", path, "", 404);
        assertEquals("original", Files.readString(source));
    }

    @Test void rejectedDeletionLeavesMetadataAndUnrecognizedFilesIntact() throws Exception {
        Path dir = ABSLibrary.getRoot().resolve(child).resolve("audio");
        Path source = Files.writeString(dir.resolve("tone.src.wav"), "original");
        Path metadata = dir.resolve("tone.json");
        String path = "/" + child + "/audio/tone";
        for (String data : List.of("broken", "{\"id\":\"other\"}", "{\"id\":\"tone\",\"srcFile\":\"tone.src.x/../tone.src.wav\"}")) {
            Files.writeString(metadata, data);
            call(ownerSession, "DELETE", path, "", 404);
            assertEquals(data, Files.readString(metadata));
            assertEquals("original", Files.readString(source));
        }
        Files.writeString(metadata, "{\"id\":\"tone\",\"srcFile\":\"tone.src.wav\"}");
        Path folder = dir.getParent().resolve("meta.json");
        String supported = Files.readString(folder);
        Files.writeString(folder, "{\"schemaVersion\":99}");
        call(ownerSession, "DELETE", path, "", 404);
        assertEquals("{\"schemaVersion\":99}", Files.readString(folder));
        assertTrue(Files.exists(metadata));
        assertTrue(Files.exists(source));
        Files.writeString(folder, supported);
        call(ownerSession, "DELETE", path, "", 200);
        assertFalse(Files.exists(metadata));
        assertFalse(Files.exists(source));
    }

    @Test void configureOnlyCanDeleteAnEmptyLeafButCannotDeleteItsParent() throws Exception {
        configure(ownerSession, child, 0, "\"CONFIGURE\"", ",\"confirmOthersConfigure\":true", 200);
        call(guestSession, "DELETE", "/" + child, "{\"revision\":0}", 409);
        call(guestSession, "DELETE", "/" + child, "{\"revision\":1}", 200);
        assertTrue(ABSLibrary.loadFolder(child).isEmpty());
        assertTrue(ABSLibrary.loadFolder(root).isPresent());
        call(guestSession, "DELETE", "/" + root, "{\"revision\":0}", 404);
    }

    @Test void sessionInvalidatedDuringSynthesisCannotCommit() throws Exception {
        TTSBridgeRegistry.set(new TTSBridge() {
            public boolean isAvailable() { return true; }
            public List<TTSEngine> listEngines() { return List.of(); }
            public byte[] synthesize(TTSSynthesisRequest request) {
                WebSessionStore.invalidate(ownerSession);
                return io.github.liquidcatmofu.abs.audio.OggFixture.ogg(1);
            }
        });
        call(ownerSession, "POST", "/" + child + "/tts", tts("private"), 404);
        assertTrue(LibraryTts.list(child).isEmpty());
    }

    @Test void configureOnlyRequiresExplicitConsentAndDoesNotPropagate() throws Exception {
        String entry = id(call(ownerSession, "POST", "/" + child + "/tts", tts("private"), 201));
        var descendant = ABSLibrary.createSubFolder(ABSLibrary.loadFolder(child).orElseThrow(), "Grandchild");
        configure(ownerSession, child, 0, "\"CONFIGURE\"", "", 409);
        String warning = configure(ownerSession, child, 0, "\"CONFIGURE\"", ",\"confirmOthersConfigure\":true", 200);
        assertTrue(warning.contains("\"othersBroader\":true"));
        assertEquals(descendant, ABSLibrary.loadFolder(descendant.id()).orElseThrow());
        call(guestSession, "GET", "/" + child, "", 404);
        call(guestSession, "DELETE", "/" + child + "/tts/" + entry, "", 200);
        assertTrue(LibraryTts.load(child, entry).isEmpty());
        configure(guestSession, child, 0, "", ",\"confirmSelfLoss\":true", 409);
        configure(guestSession, child, 1, "", "", 409);
        configure(guestSession, child, 1, "", ",\"confirmSelfLoss\":true", 200);
        configure(guestSession, child, 2, "\"WRITE\"", "", 404);
    }
}
