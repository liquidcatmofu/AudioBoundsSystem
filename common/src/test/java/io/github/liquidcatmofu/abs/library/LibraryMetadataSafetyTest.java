package io.github.liquidcatmofu.abs.library;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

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

    private static void writeMalformed(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, "{not-json");
    }
}
