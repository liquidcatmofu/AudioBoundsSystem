package io.github.liquidcatmofu.abs.library;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LibraryMetadataSafetyTest {
    @TempDir
    Path tempDir;

    @BeforeEach
    void initializeLibrary() {
        ABSLibrary.init(tempDir);
    }

    @Test
    void malformedEntryJsonIsTreatedAsMissing() throws IOException {
        String id = ABSLibrary.ensureRoot(java.util.UUID.randomUUID(), "Music").id();
        Path folder = ABSLibrary.getRoot().resolve(id);
        writeMalformed(folder.resolve("audio/broken.json"));
        writeMalformed(folder.resolve("tts/broken.json"));
        writeMalformed(folder.resolve("sequences/broken.json"));
        writeMalformed(ABSLibrary.getRoot().resolve("broken/meta.json"));

        assertTrue(LibraryAudio.load(id, "broken").isEmpty());
        assertTrue(LibraryTts.load(id, "broken").isEmpty());
        assertTrue(LibrarySequence.load(id, "broken").isEmpty());
        assertTrue(ABSLibrary.loadFolder("broken").isEmpty());
    }

    @Test
    void folderSaveRejectsUnsafeIds() {
        assertThrows(IllegalArgumentException.class, () -> new LibraryFolder(
                "../../outside", "Unsafe", null, java.util.UUID.randomUUID(), "Owner", null, 0, 0));
        assertThrows(IOException.class, () -> ABSLibrary.saveFolder(null));
    }

    @Test
    void preservesUnknownFieldsWithoutRestoringRemovedKnownMetadataFields() throws IOException {
        Path file = tempDir.resolve("audio-entry.json");
        Files.writeString(file, "{\"id\":\"audio\",\"displayName\":\"Old\","
                + "\"srcFile\":\"old.src.ogg\",\"futureField\":{\"nested\":true},"
                + "\"replacedUnknown\":\"old\"}", StandardCharsets.UTF_8);
        String preserved = LibraryJson.preserve(file,
                "{\"id\":\"audio\",\"displayName\":\"New\",\"replacedUnknown\":\"new\"}",
                Set.of("id", "displayName", "srcFile"));
        JsonObject json = JsonParser.parseString(preserved).getAsJsonObject();
        assertEquals("New", json.get("displayName").getAsString());
        assertFalse(json.has("srcFile"));
        assertTrue(json.getAsJsonObject("futureField").get("nested").getAsBoolean());
        assertEquals("new", json.get("replacedUnknown").getAsString());
    }

    @Test
    void folderMetadataPreservesUnknownFieldsWhenRewritingKnownFields() throws IOException {
        UUID owner = UUID.randomUUID();
        LibraryFolder original = new LibraryFolder("music", "Old", null, owner, "Owner",
                null, 1, 0);
        Path file = tempDir.resolve("folder.json");
        JsonObject stale = JsonParser.parseString(LibraryFolderMetadata.encode(original))
                .getAsJsonObject();
        stale.addProperty("futureFolderField", "keep");
        Files.writeString(file, stale.toString(), StandardCharsets.UTF_8);

        String encoded = LibraryFolderMetadata.encodePreserving(file, original.renamed("New"));
        JsonObject json = JsonParser.parseString(encoded).getAsJsonObject();
        assertEquals("New", json.get("displayName").getAsString());
        assertEquals("keep", json.get("futureFolderField").getAsString());
    }

    private static void writeMalformed(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, "{not-json");
    }
}
