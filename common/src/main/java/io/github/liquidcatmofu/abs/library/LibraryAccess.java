package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;

import static io.github.liquidcatmofu.abs.library.FolderAccess.Permission.*;

/** Request-bound identity. Only the trusted host supplies the current online/OP checks. */
public final class LibraryAccess {
    private final UUID player;
    private final BooleanSupplier operator;
    private final Path root;

    public LibraryAccess(UUID player, BooleanSupplier operator) {
        this.player = Objects.requireNonNull(player);
        this.operator = Objects.requireNonNull(operator);
        this.root = ABSLibrary.getRoot();
    }

    public UUID player() { return player; }

    public static final class Denied extends SecurityException {}
    public static final class Conflict extends RuntimeException {}
    public static final class ConfirmationRequired extends RuntimeException {}

    public record Ticket(LibraryFolder folder, FolderAccess access) {}

    @FunctionalInterface
    public interface Operation<T> {
        T apply(View view) throws IOException;
    }

    public View viewForRead() {
        synchronized (ManagementState.class) {
            synchronized (ABSLibrary.class) {
                if (root == null || root != ABSLibrary.getRoot()) throw new Denied();
                return snapshot(player, operator.getAsBoolean());
            }
        }
    }

    static View snapshot(UUID player, boolean op) {
        if (!Thread.holdsLock(ManagementState.class) || !Thread.holdsLock(ABSLibrary.class))
            throw new IllegalStateException("Library snapshot outside authorization boundary");
        OrganizationDirectory.Snapshot directory;
        try {
            directory = SpeechAuthorizationServiceRegistry.management().directory().snapshot();
        } catch (IllegalStateException unavailable) {
            directory = null;
        }
        return new View(player, op, directory);
    }

    // Same monitor as synchronized ManagementState.transact. Never acquire these in reverse order.
    // Only metadata checks and publication belong here. No request body, codec or provider work.
    public <T> T locked(Operation<T> action) throws IOException {
        synchronized (ManagementState.class) {
            synchronized (ABSLibrary.class) {
                return action.apply(viewForRead());
            }
        }
    }

    public BlockLibrary.Media preview(String folder, String type, String id) throws IOException {
        return locked(view -> {
            view.require(folder, READ);
            return BlockLibrary.verifiedMedia(folder, type, id);
        });
    }

    public Ticket begin(String id, FolderAccess.Permission permission) throws IOException {
        return locked(v -> v.require(id, permission));
    }

    public <T> T publish(Ticket expected, Operation<T> action) throws IOException {
        return locked(v -> {
            Ticket actual = v.require(expected.folder().id(), WRITE);
            if (!actual.equals(expected)) throw new Conflict();
            return action.apply(v);
        });
    }

    public List<LibraryFolder> list() throws IOException {
        return viewForRead().list();
    }

    public LibraryFolder configure(String id, long revision, int bits, boolean confirmOthers,
                                   boolean confirmLoss) throws IOException {
        SpeechAuthorizationServiceRegistry.requireFeature("library_acl");
        return locked(view -> {
            Ticket current = view.require(id, CONFIGURE);
            LibraryFolder f = current.folder();
            if (revision != f.revision()) throw new Conflict();
            LibraryFolder next = new LibraryFolder(id, f.displayName(), f.parentId(), f.ownerUuid(),
                    f.ownerName(), f.organizationId(), bits, revision);
            boolean grantsOthers = (bits & ~f.permissionBits() & 32) != 0;
            boolean losesAccess = (current.access().permissions() & ~view.evaluate(next).permissions()) != 0;
            if ((grantsOthers && !confirmOthers) || (losesAccess && !confirmLoss)) throw new ConfirmationRequired();
            return ABSLibrary.saveFolder(next);
        });
    }

    public static final class NonEmpty extends RuntimeException {}

    public record DeletionPlan(String target, Map<String, Long> revisions) {
        public DeletionPlan { revisions = Map.copyOf(revisions); }
    }

    /** All folders are flat siblings. A partial directory scan cannot prove a leaf is childless. */
    public DeletionPlan planDeletion(String id) throws IOException {
        return locked(v -> deletionPlan(v, id));
    }

    private DeletionPlan deletionPlan(View v, String id) throws IOException {
        if (v.require(id, CONFIGURE).folder().isRoot()) throw new Denied();
        Map<String, List<String>> children = new HashMap<>();
        try (var dirs = Files.list(root)) {
            for (Path dir : dirs.filter(Files::isDirectory).toList()) {
                LibraryFolder f = v.load(dir.getFileName().toString());
                if (!f.isRoot()) children.computeIfAbsent(f.parentId(), k -> new ArrayList<>()).add(f.id());
            }
        }
        Map<String, Long> revisions = new HashMap<>();
        Deque<String> pending = new ArrayDeque<>();
        pending.add(id);
        while (!pending.isEmpty()) {
            String next = pending.remove();
            LibraryFolder f = v.require(next, CONFIGURE).folder();
            if (revisions.put(next, f.revision()) != null) throw new Denied();
            pending.addAll(children.getOrDefault(next, List.of()));
        }
        return new DeletionPlan(id, revisions);
    }

    public void deleteEmptyFolder(DeletionPlan expected) throws IOException {
        locked(v -> {
            if (!deletionPlan(v, expected.target()).equals(expected)) throw new Conflict();
            if (expected.revisions().size() != 1) throw new NonEmpty();
            Path folder = root.resolve(expected.target());
            try (var files = Files.list(folder)) {
                for (Path file : files.toList()) {
                    if (file.getFileName().toString().equals("meta.json")) continue;
                    if (!Set.of("audio", "tts", "sequences").contains(file.getFileName().toString())
                            || !Files.isDirectory(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw new NonEmpty();
                    try (var entries = Files.list(file)) {
                        if (entries.findAny().isPresent()) throw new NonEmpty();
                    }
                }
            }
            // A single atomic detach. Do not fall back to walking and deleting files.
            Path retired = root.resolveSibling("abs_library_retired");
            if (Files.isSymbolicLink(retired)) throw new Denied();
            Files.createDirectories(retired);
            Files.move(folder, retired.resolve(UUID.randomUUID().toString()), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            return null;
        });
    }

    public static final class View {
        private final UUID player;
        private final boolean operator;
        private final OrganizationDirectory.Snapshot directory;
        private final long generation = ABSLibrary.generation();

        boolean operator() { return operator; }
        OrganizationDirectory.Snapshot directory() { return directory; }

        private View(UUID player, boolean operator, OrganizationDirectory.Snapshot directory) {
            this.player = player;
            this.operator = operator;
            this.directory = directory;
        }

        public List<LibraryFolder> list() throws IOException {
            List<LibraryFolder> result = new ArrayList<>();
            try (var dirs = Files.list(ABSLibrary.getRoot())) {
                for (Path dir : dirs.filter(Files::isDirectory).toList()) {
                    String id = dir.getFileName().toString();
                    if (readable(id)) result.add(visible(id));
                }
            }
            result.sort(Comparator.comparing(LibraryFolder::id));
            return result;
        }

        public boolean current() {
            synchronized (ManagementState.class) {
                return generation == ABSLibrary.generation();
            }
        }

        private LibraryFolder load(String id) {
            if (!ABSLibrary.isSafeId(id)) throw new Denied();
            synchronized (ManagementState.class) {
                synchronized (ABSLibrary.class) {
                    if (generation != ABSLibrary.generation()) throw new Denied();
                    return ABSLibrary.loadFolder(id).orElseThrow(Denied::new);
                }
            }
        }

        private FolderAccess evaluate(LibraryFolder folder) {
            return SpeechAuthorizationServiceRegistry.libraryPolicy()
                    .evaluate(folder, player, operator, directory);
        }

        LibraryFolder checked(String id) {
            LibraryFolder folder = load(id);
            Set<String> visited = new HashSet<>();
            for (LibraryFolder current = folder; current != null;
                    current = current.isRoot() ? null : load(current.parentId())) {
                if (!visited.add(current.id())) throw new Denied();
            }
            return folder;
        }

        public Ticket require(String id, FolderAccess.Permission permission) {
            LibraryFolder folder = checked(id);
            FolderAccess access = evaluate(folder);
            if (!access.allows(permission)) throw new Denied();
            return new Ticket(folder, access);
        }

        public boolean readable(String id) {
            try {
                require(id, READ);
                return true;
            } catch (Denied hidden) {
                return false;
            }
        }

        // Display-only projection: an inaccessible parent is indistinguishable from a missing parent.
        public LibraryFolder visible(String id) {
            LibraryFolder f = require(id, READ).folder();
            if (f.isRoot() || readable(f.parentId())) return f;
            return new LibraryFolder(id, f.displayName(), null, f.ownerUuid(), f.ownerName(),
                    f.organizationId(), f.permissionBits(), f.revision());
        }

        public String displayName(String ref) {
            return displayName(ref, true);
        }

        private String displayName(String ref, boolean allowSequence) {
            if (!LibraryRef.isLibRef(ref)) throw new Denied();
            String[] parts = ref.substring(LibraryRef.PREFIX.length()).split("/", -1);
            if (parts.length != 3 || !ABSLibrary.isSafeId(parts[2])) throw new Denied();
            if (!allowSequence && parts[1].equals("sequence")) throw new Denied();
            require(parts[0], READ);
            String name = switch (parts[1]) {
                case "audio" -> LibraryAudio.load(parts[0], parts[2]).map(e -> e.displayName).orElseThrow(Denied::new);
                case "tts" -> LibraryTts.load(parts[0], parts[2]).map(e -> e.displayName).orElseThrow(Denied::new);
                case "sequence" -> LibrarySequence.load(parts[0], parts[2]).filter(this::canReadSteps)
                        .map(e -> e.displayName).orElseThrow(Denied::new);
                default -> throw new Denied();
            };
            if (!current()) throw new Denied();
            return name;
        }

        public void checkSteps(List<SequenceStep> steps) {
            if (steps == null) throw new Denied();
            for (SequenceStep step : steps) {
                if (step == null) throw new Denied();
                displayName(step.audioRef, false);
            }
        }

        public boolean canReadSteps(SequenceEntry entry) {
            try {
                checkSteps(entry.steps);
                return true;
            } catch (Denied hidden) {
                return false;
            }
        }
    }
}
