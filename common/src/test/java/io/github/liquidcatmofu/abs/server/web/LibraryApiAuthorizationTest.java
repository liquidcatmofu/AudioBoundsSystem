package io.github.liquidcatmofu.abs.server.web;

import com.google.gson.JsonParser;
import io.github.liquidcatmofu.abs.library.*;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;
import io.github.liquidcatmofu.abs.ttsbridge.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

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
        var folder = ABSLibrary.ensureRoot(owner, "PrivateParent");
        root = folder.id();
        child = ABSLibrary.createSubFolder(folder, "VisibleChild").id();
        ABSLibrary.createSubFolder(folder, "PrivateSibling");
        previous = TTSBridgeRegistry.get();
        TTSBridgeRegistry.set(new TTSBridge() {
            public boolean isAvailable() { return true; }
            public List<TTSEngine> listEngines() { return List.of(); }
            public byte[] synthesize(TTSSynthesisRequest request) { return new byte[]{'O','g','g','S',4}; }
        });
    }

    @AfterEach void stop() {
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
        api.dispatch(exchange, true);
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

    @Test void publicationSessionAndCsrfRemainIndependentGates() throws Exception {
        var exchange = request(ownerSession, "GET", "", "");
        api.handle(exchange);
        assertEquals(503, exchange.getResponseCode());
        assertTrue(ABSLibrary.listAccessible(owner, true).isEmpty());
        exchange = request(ownerSession, "PATCH", "/" + child, "{\"displayName\":\"wrong\"}");
        exchange.getRequestHeaders().remove(WebAuthHelper.CSRF_HEADER);
        api.dispatch(exchange, true);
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
        assertEquals("OggS", call(guestSession, "GET", path + "/preview", "", 200));
        call(guestSession, "PATCH", path, "{\"displayName\":\"Denied\"}", 404);
        configure(ownerSession, child, 2, "\"CONFIGURE\"", ",\"confirmOthersConfigure\":true", 200);
        call(guestSession, "DELETE", "/" + child, "{\"revision\":3}", 409);
        call(guestSession, "DELETE", path, "", 200);
        assertFalse(Files.exists(metadata));
        assertEquals("OggS", Files.readString(cache));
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
                return new byte[]{'O','g','g','S',7};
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
