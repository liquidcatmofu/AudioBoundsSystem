package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;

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
    private static volatile Path libraryRoot;
    private static long generation;
    private static boolean unavailable;
    // Only blocked resources need a live fence. Completed history is reconciled at startup.
    private static List<String> pending = List.of();
    private static final java.util.Set<String> inconsistent = new java.util.HashSet<>();

    static synchronized long generation() { return generation; }

    public static synchronized void fence(List<LibraryChange> records) {
        pending = records.stream().filter(c -> c.status() == LibraryChange.Status.PENDING)
                .map(c -> c.before().id()).toList();
        generation++;
    }

    public static synchronized void suspend() {
        unavailable = true;
        generation++;
    }

    public static synchronized void verifyHistory(List<LibraryChange> records) {
        var latest = new java.util.HashMap<String, LibraryFolder>();
        for (var c : records) {
            if (c.status() == LibraryChange.Status.COMPLETE)
                latest.merge(c.after().id(), c.after(), (x, y) -> x.revision() > y.revision() ? x : y);
        }
        latest.forEach((id, expected) -> {
            if (pending.contains(id)) return;
            try {
                // Completed non-root leaves may have been retired by an authorized delete.
                if (!expected.isRoot() && Files.notExists(directory(id), LinkOption.NOFOLLOW_LINKS)) return;
                var actual = readStored(id);
                if (actual.revision() >= expected.revision()
                        && (actual.revision() != expected.revision() || actual.equals(expected))
                        && actual.ownerUuid().equals(expected.ownerUuid())
                        && Objects.equals(actual.organizationId(), expected.organizationId())
                        && Objects.equals(actual.parentId(), expected.parentId())) return;
            } catch (IOException ignored) {
                // Fence missing and malformed resources as well as stale generations.
            }
            inconsistent.add(id);
            AudioBoundsSystem.LOGGER.error("ABS: Library folder conflicts with committed history: {}", id);
        });
    }

    static volatile boolean published;

    private ABSLibrary() {}

    public static synchronized void init(Path serverDir) {
        published = false;
        libraryRoot = serverDir.resolve("abs_library");
        unavailable = false;
        inconsistent.clear();
        fence(List.of());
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

    /** Publication stays closed through M and release review. Authorization is always mandatory. */
    public static boolean isPublished() { return published; }

    public static synchronized void invalidateViews() { generation++; }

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

    static synchronized LibraryFolder readFolder(String id) throws IOException {
        if (unavailable || pending.contains(id) || inconsistent.contains(id))
            throw new IOException("Library resource suspended: " + id);
        return readStored(id);
    }

    static LibraryFolder readStored(String id) throws IOException {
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

    public static final class IncompleteScan extends IOException {
        private IncompleteScan() { super("Incomplete static Library root scan"); }
    }

    public static synchronized LibraryFolder ensureRoot(UUID owner, String name) throws IOException {
        if (unavailable || Files.isSymbolicLink(libraryRoot)) throw new IOException("Unsafe Library");
        LibraryFolder first = null;
        boolean incomplete = !pending.isEmpty() || !inconsistent.isEmpty();
        var parents = new java.util.HashMap<String, String>();
        try (var entries = Files.list(libraryRoot)) {
            for (Path dir : entries.toList()) {
                if (Files.isRegularFile(dir, LinkOption.NOFOLLOW_LINKS)) continue;
                try {
                    LibraryFolder folder = readFolder(dir.getFileName().toString());
                    parents.put(folder.id(), folder.parentId());
                    if (folder.isRoot() && owner.equals(folder.ownerUuid())
                            && (first == null || folder.id().compareTo(first.id()) < 0)) first = folder;
                } catch (IOException failure) {
                    incomplete = true;
                }
            }
        }
        if (first != null) return first;
        if (incomplete)
            throw new IncompleteScan();
        verifyParents(parents);
        return create(LibraryFolder.root(owner, name));
    }

    private static void verifyParents(java.util.Map<String, String> parents) throws IncompleteScan {
        var verified = new java.util.HashSet<String>();
        for (String start : parents.keySet()) {
            var path = new java.util.HashSet<String>();
            for (String at = start; at != null && !verified.contains(at); at = parents.get(at)) {
                if (!parents.containsKey(at) || !path.add(at)) throw new IncompleteScan();
            }
            verified.addAll(path);
        }
    }

    /** Called only by the world transaction, under ManagementState -> ABSLibrary. Never a retirement permit. */
    public static synchronized void requireDetached(OrganizationId organization, List<LibraryChange> changes)
            throws IOException {
        Objects.requireNonNull(organization);
        if (unavailable || !inconsistent.isEmpty() || !Files.isDirectory(libraryRoot, LinkOption.NOFOLLOW_LINKS))
            throw new IncompleteScan();
        for (var change : changes) {
            if (change.status() == LibraryChange.Status.PENDING
                    && (organization.equals(change.before().organizationId())
                    || organization.equals(change.after().organizationId())))
                throw new IOException("Pending Library association decision: " + change.id());
        }
        if (!pending.isEmpty()) throw new IncompleteScan();
        var parents = new java.util.HashMap<String, String>();
        try (var entries = Files.newDirectoryStream(libraryRoot)) {
            for (Path dir : entries) {
                String id = dir.getFileName().toString();
                if (id.startsWith(".upload-") && Files.isRegularFile(dir, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)
                        || !Files.isRegularFile(dir.resolve("meta.json"), LinkOption.NOFOLLOW_LINKS))
                    throw new IncompleteScan();
                var folder = readFolder(id);
                for (String category : List.of("audio", "tts", "sequences")) {
                    if (!Files.isDirectory(dir.resolve(category), LinkOption.NOFOLLOW_LINKS)) throw new IncompleteScan();
                }
                if (organization.equals(folder.organizationId())) throw new IOException("Linked Library folder: " + id);
                parents.put(id, folder.parentId());
            }
        } catch (java.nio.file.DirectoryIteratorException failed) {
            throw failed.getCause();
        }
        verifyParents(parents);
        for (var change : changes) {
            if (change.status() == LibraryChange.Status.COMPLETE && change.after().isRoot()
                    && !parents.containsKey(change.after().id())) throw new IncompleteScan();
        }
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
        invalidateViews();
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
