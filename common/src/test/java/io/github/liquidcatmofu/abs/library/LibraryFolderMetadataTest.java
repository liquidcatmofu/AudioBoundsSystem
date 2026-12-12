package io.github.liquidcatmofu.abs.library;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.server.ServerAudioCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LibraryFolderMetadataTest {
    @TempDir Path world;
    private final UUID owner = UUID.randomUUID();
    private Path metadata;

    @BeforeEach
    void init() {
        ABSLibrary.init(world);
        metadata = ABSLibrary.getRoot().resolve(owner.toString()).resolve("meta.json");
    }

    private LibraryFolder createRoot() throws IOException {
        var root = ABSLibrary.ensureRoot(owner, "Owner");
        metadata = ABSLibrary.getRoot().resolve(root.id()).resolve("meta.json");
        return root;
    }

    @Test
    void rootDefaultsAndIndependentChildRoundTrip() throws IOException {
        LibraryFolder root = createRoot();
        assertNotEquals(owner.toString(), root.id());
        assertEquals(0, root.permissionBits());
        assertNull(root.organizationId());
        assertEquals(root, ABSLibrary.readFolder(root.id()));
        assertFalse(Files.readString(metadata).contains("allowedPlayers"));
        assertEquals(1, json().get("schemaVersion").getAsInt());
        var org = new OrganizationId("company_a");
        LibraryFolder parent = ABSLibrary.saveFolder(new LibraryFolder(root.id(), "音源", null,
                owner, "Owner", org, 29, root.revision()));
        assertEquals(1, parent.revision());
        assertThrows(IOException.class, () -> ABSLibrary.createSubFolder(root, "stale"));
        assertThrows(IOException.class, () -> ABSLibrary.saveFolder(root));
        var child = ABSLibrary.createSubFolder(parent, "駅");
        assertEquals(parent.id(), child.parentId());
        assertEquals(owner, child.ownerUuid());
        assertEquals(org, child.organizationId());
        assertEquals(29, child.permissionBits());
        assertEquals(0, child.revision());
        assertEquals(parent, ABSLibrary.readFolder(parent.id()));
        var updated = ABSLibrary.saveFolder(new LibraryFolder(parent.id(), "Changed", null,
                owner, "Owner", null, 0, parent.revision()));
        ABSLibrary.init(world);
        assertEquals(updated, ABSLibrary.ensureRoot(owner, "Owner"));
        assertEquals(child, ABSLibrary.readFolder(child.id()));
    }

    @Test
    void everyMaskRoundTripsWithoutChangingItsClassBits() throws IOException {
        var current = createRoot();
        for (int value = 0; value < 64; value++) {
            current = ABSLibrary.saveFolder(new LibraryFolder(current.id(), "Folder", null,
                    owner, "Owner", new OrganizationId("company_a"), value, current.revision()));
            assertEquals(current, ABSLibrary.readFolder(current.id()));
            assertEquals(value, json().get("permissionBits").getAsInt());
        }
    }

    @Test
    void rejectsInvalidFieldsWithoutDefaultsOrTruncation() throws IOException {
        var root = createRoot();
        String good = Files.readString(metadata);
        for (String field : List.of("schemaVersion", "permissionBits", "ownerUuid", "revision")) {
            JsonObject bad = JsonParser.parseString(good).getAsJsonObject();
            bad.remove(field);
            reject(bad.toString(), root);
        }
        for (String value : List.of("-1", "64", "256", "1.5", "null", "\"7\"", "4294967296")) {
            JsonObject bad = JsonParser.parseString(good).getAsJsonObject();
            bad.add("permissionBits", JsonParser.parseString(value));
            reject(bad.toString(), root);
        }
        JsonObject bad = JsonParser.parseString(good).getAsJsonObject();
        bad.addProperty("ownerUuid", "1-2-3-4-5");
        reject(bad.toString(), root);
        bad = JsonParser.parseString(good).getAsJsonObject();
        bad.addProperty("revision", -1);
        reject(bad.toString(), root);
        bad = JsonParser.parseString(good).getAsJsonObject();
        bad.addProperty("schemaVersion", 2);
        reject(bad.toString(), root);
        reject(good.replaceFirst("\\{", "{\"schemaVersion\":1,"), root);
        bad = JsonParser.parseString(good).getAsJsonObject();
        bad.addProperty("id", "another");
        reject(bad.toString(), root);
        bad = JsonParser.parseString(good).getAsJsonObject();
        bad.add("allowedPlayers", new com.google.gson.JsonArray());
        reject(bad.toString(), root);
    }

    @Test
    void legacyAndIncompleteRootsAreNeverRecreatedOrSwept() throws IOException {
        Files.createDirectories(metadata.getParent());
        assertThrows(IOException.class, () -> ABSLibrary.ensureRoot(owner, "Owner"));
        assertFalse(Files.exists(metadata));
        String legacy = "{\"ownerUuid\":\"" + owner + "\",\"allowedPlayers\":[]}";
        reject(legacy, LibraryFolder.root(owner, "Owner"));
        assertTrue(assertThrows(IOException.class, () -> ABSLibrary.readFolder(owner.toString()))
                .getMessage().contains("legacy"));
        Path entry = metadata.resolveSibling("sequences").resolve("legacy.json");
        Files.createDirectories(entry.getParent());
        Files.writeString(entry, "{}");
        assertTrue(LibrarySequence.load(owner.toString(), "legacy").isEmpty());
        assertFalse(LibrarySequence.delete(owner.toString(), "legacy"));
        assertThrows(IOException.class, () -> LibrarySequence.create(owner.toString(), "New", List.of(), owner));
        LibraryAccess actor = new LibraryAccess(owner, () -> true);
        assertThrows(LibraryAccess.Denied.class, () -> LibraryAudio.importAudio(actor, owner.toString(),
                new java.io.ByteArrayInputStream(new byte[0]), 10, "a"));
        assertThrows(LibraryAccess.Denied.class, () -> LibraryTts.synthesize(actor, actor.begin(owner.toString(), FolderAccess.Permission.WRITE),
                null, "New", null, "", null));
        assertEquals("{}", Files.readString(entry));
        assertFalse(Files.exists(metadata.resolveSibling("audio")));
        assertFalse(Files.exists(metadata.resolveSibling("tts")));
        ServerAudioCache.init(world);
        Path audio = ServerAudioCache.getDirectory().resolve("protected.ogg");
        Files.writeString(audio, "fixture");
        Files.setLastModifiedTime(audio, FileTime.fromMillis(1));
        ABSLibrary.init(world);
        LibraryCacheMaintenance.start();
        LibraryCacheMaintenance.stop();
        assertEquals("fixture", Files.readString(audio));
        assertEquals(legacy, Files.readString(metadata));
    }

    @Test
    void stagedMetadataIsNotPublishedEvenToOperator() throws IOException {
        var root = createRoot();
        ServerAudioCache.init(world);
        Files.writeString(metadata.resolveSibling("audio").resolve("tone.json"),
                "{\"id\":\"tone\",\"displayName\":\"hidden\",\"cacheFile\":\"tone.ogg\"}");
        Files.writeString(ServerAudioCache.getDirectory().resolve("tone.ogg"), "fixture");
        String ref = LibraryRef.of(root.id(), "audio", "tone");
        assertTrue(LibraryAudio.load(root.id(), "tone").isPresent());
        assertTrue(LibraryRef.resolve(ref).isEmpty());
        assertEquals("", LibraryRef.resolveDisplayName(ref));
        assertFalse(ABSLibrary.isPublished());
        assertFalse(ABSLibrary.canResolve(root.id()));
        assertEquals(FolderAccess.DENIED, ABSLibrary.access(root, owner, true));
        assertTrue(ABSLibrary.listAccessible(owner, true).isEmpty());
    }

    private JsonObject json() throws IOException {
        return JsonParser.parseString(Files.readString(metadata)).getAsJsonObject();
    }

    private void reject(String content, LibraryFolder replacement) throws IOException {
        Files.writeString(metadata, content);
        assertThrows(IOException.class, () -> ABSLibrary.readFolder(metadata.getParent().getFileName().toString()));
        assertThrows(IOException.class, () -> ABSLibrary.ensureRoot(owner, "Owner"));
        assertThrows(IOException.class, () -> ABSLibrary.saveFolder(replacement));
        assertEquals(content, Files.readString(metadata));
    }
}
