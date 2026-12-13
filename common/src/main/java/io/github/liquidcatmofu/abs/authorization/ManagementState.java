package io.github.liquidcatmofu.abs.authorization;

import io.github.liquidcatmofu.abs.library.ABSLibrary;
import io.github.liquidcatmofu.abs.library.LibraryChange;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Process-local access to the current world's unified management snapshot. */
public final class ManagementState {
    private static ManagementStateStore store;
    private static Clock clock = Clock.systemUTC();

    private ManagementState() {}

    public static synchronized void init(Path worldRoot) throws IOException {
        Path expected = worldRoot.resolve("abs_speech").resolve("management-state.json")
                .toAbsolutePath().normalize();
        if (store != null) {
            if (store.snapshotPath().equals(expected)) return;
        }
        open(worldRoot);
    }

    /** A server restart must reopen even if the path is unchanged in the same JVM. */
    public static synchronized void open(Path worldRoot) throws IOException {
        store = null;
        try {
            store = ManagementStateStore.open(worldRoot, clock);
            store.upgradeForServer();
            ABSLibrary.fence(store.snapshot().libraryChanges());
            ABSLibrary.verifyHistory(store.snapshot().libraryChanges());
        } catch (IOException | RuntimeException e) {
            store = null;
            ABSLibrary.suspend();
            throw e;
        }
    }

    public static final class ReconciliationRequired extends IOException {
        private final java.util.UUID request;

        private ReconciliationRequired(java.util.UUID request, IOException cause) {
            super("Uncertain Library request " + request, cause);
            this.request = request;
        }

        public java.util.UUID request() { return request; }
    }

    public static synchronized ManagementStateSnapshot librarySnapshot() {
        ensureInitialized();
        if (!store.snapshotPath().getParent().resolveSibling("abs_library")
                .equals(ABSLibrary.getRoot().toAbsolutePath().normalize()))
            throw new IllegalStateException("Library world changed");
        return store.snapshot();
    }

    public static synchronized void recordLibrary(SpeechActorRef actor, LibraryChange expected,
                                                   LibraryChange next) throws IOException {
        ensureInitialized();
        synchronized (ABSLibrary.class) {
            librarySnapshot();
            try {
                var saved = store.record(actor, expected, next);
                ABSLibrary.fence(saved.libraryChanges());
            } catch (IOException e) {
                if (store.uncertain()) throw new ReconciliationRequired(next.id(), e);
                throw e;
            } finally {
                if (store.uncertain()) ABSLibrary.suspend();
            }
        }
    }

    public static synchronized boolean isInitialized() {
        return store != null;
    }

    public static synchronized ManagementStateSnapshot snapshot() {
        ensureInitialized();
        return store.snapshot();
    }

    public static synchronized ManagementStateSnapshot transact(
            SpeechActorRef actor,
            AuthorizationScope scope,
            String action,
            String targetId,
            Map<String, String> details,
            UnaryOperator<ManagementStateContent> mutation
    ) throws IOException {
        ensureInitialized();
        try {
            var next = store.transact(actor, scope, action, targetId, details, mutation);
            ABSLibrary.invalidateViews();
            return next;
        } finally {
            if (store.uncertain()) ABSLibrary.suspend();
        }
    }

    public static synchronized void resetForTests(Clock testClock) {
        store = null;
        clock = testClock;
    }

    private static void ensureInitialized() {
        if (store == null) throw new IllegalStateException("management state is not initialized");
    }
}
