package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class ABSLibrary {
    private static final Pattern SAFE_ID = Pattern.compile("^[a-z0-9_-]{1,64}$");
    private static Path libraryRoot;
    private static boolean gameTestServer;

    private ABSLibrary() {}

    public static void init(Path serverDir) {
        init(serverDir, null);
    }

    public static synchronized void init(Path serverDir, MinecraftServer server) {
        libraryRoot = serverDir.resolve("abs_library");
        gameTestServer = server instanceof GameTestServer;
        try {
            Files.createDirectories(libraryRoot);
            // Diagnose incompatible folders even while normal Library requests are gated.
            try (Stream<Path> dirs = Files.list(libraryRoot)) {
                dirs.filter(Files::isDirectory).forEach(dir -> loadFolder(dir.getFileName().toString()));
            }
        } catch (IOException | RuntimeException e) {
            AudioBoundsSystem.LOGGER.error("ABS: failed to initialize abs_library", e);
        }
    }

    /** C/D review barrier. Remove only after every operation enforces the resource policy. */
    public static boolean isPublished() {
        return false;
    }

    public static boolean canResolve(String id) {
        // Only isolated headless GameTest fixtures may resolve before F supplies an execution subject.
        return gameTestServer && loadFolder(id).isPresent();
    }

    public static Path getRoot() {
        return libraryRoot;
    }

    /** フォルダ ID がパス安全か（UUID 文字列も通る） */
    public static boolean isSafeId(String id) {
        return id != null && SAFE_ID.matcher(id).matches();
    }

    private static Path directory(String id) throws IOException {
        if (!isSafeId(id) || libraryRoot == null || Files.isSymbolicLink(libraryRoot)) {
            throw new IOException("Unsafe folder ID or unavailable static Library");
        }
        Path dir = libraryRoot.resolve(id);
        if (Files.isSymbolicLink(dir) || Files.isSymbolicLink(dir.resolve("meta.json"))) {
            throw new IOException("Linked folder metadata is unsupported: " + id);
        }
        return dir;
    }

    static LibraryFolder readFolder(String id) throws IOException {
        Path dir = directory(id);
        for (String category : List.of("audio", "tts", "sequences")) {
            if (Files.isSymbolicLink(dir.resolve(category))) throw new IOException("Linked entry directory");
        }
        return LibraryFolderMetadata.read(dir.resolve("meta.json"), id);
    }

    public static Optional<LibraryFolder> loadFolder(String id) {
        try {
            return Optional.of(readFolder(id));
        } catch (IOException e) {
            AudioBoundsSystem.LOGGER.warn("ABS: rejected static Library folder {}: {}", id, e.getMessage());
            return Optional.empty();
        }
    }

    private static LibraryFolder create(LibraryFolder folder) throws IOException {
        Path dir = directory(folder.id());
        // Reserve a new directory. Never populate an existing, unreadable or unversioned folder.
        Files.createDirectory(dir);
        Files.createDirectory(dir.resolve("audio"));
        Files.createDirectory(dir.resolve("tts"));
        Files.createDirectory(dir.resolve("sequences"));
        LibraryFolderMetadata.write(dir.resolve("meta.json"), folder);
        return folder;
    }

    public static synchronized LibraryFolder ensureRoot(UUID owner, String name) throws IOException {
        String id = owner.toString();
        if (Files.notExists(directory(id), LinkOption.NOFOLLOW_LINKS)) {
            return create(LibraryFolder.root(owner, name));
        }
        LibraryFolder folder = readFolder(id);
        if (!folder.isRoot() || !owner.equals(folder.ownerUuid())) {
            throw new IOException("Static Library root identity mismatch: " + id);
        }
        return folder;
    }

    public static synchronized LibraryFolder createSubFolder(LibraryFolder parent, String name) throws IOException {
        if (!readFolder(parent.id()).equals(parent)) throw new IOException("Stale parent folder");
        return create(parent.child(name));
    }

    /** Compare and replace under the same lock as root/child creation. No media work in this section. */
    static synchronized LibraryFolder saveFolder(LibraryFolder proposed) throws IOException {
        if (proposed == null) throw new IOException("Missing folder");
        LibraryFolder current = readFolder(proposed.id());
        if (current.revision() != proposed.revision()
                || !Objects.equals(current.parentId(), proposed.parentId())) {
            throw new IOException("Stale folder revision or changed parent: " + proposed.id());
        }
        LibraryFolder next = proposed.nextRevision();
        LibraryFolderMetadata.write(directory(next.id()).resolve("meta.json"), next);
        return next;
    }

    public static synchronized LibraryFolder rename(LibraryFolder folder, String name) throws IOException {
        if (!readFolder(folder.id()).equals(folder)) throw new IOException("Stale folder");
        return saveFolder(folder.renamed(name));
    }

    public static FolderAccess access(LibraryFolder folder, UUID player, boolean operator) {
        if (!isPublished() || folder == null || player == null) return FolderAccess.DENIED;
        try {
            return new LibraryAccess(player, () -> operator).begin(folder.id(), FolderAccess.Permission.READ).access();
        } catch (IOException | LibraryAccess.Denied unavailable) {
            return FolderAccess.DENIED;
        }
    }

    public static List<LibraryFolder> listAccessible(UUID player, boolean operator) {
        if (!isPublished() || player == null) return List.of();
        try {
            return new LibraryAccess(player, () -> operator).list();
        } catch (IOException | LibraryAccess.Denied unavailable) {
            return List.of();
        }
    }
}
