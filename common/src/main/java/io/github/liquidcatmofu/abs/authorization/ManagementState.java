package io.github.liquidcatmofu.abs.authorization;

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
        store = ManagementStateStore.open(worldRoot, clock);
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
        return store.transact(actor, scope, action, targetId, details, mutation);
    }

    public static synchronized void resetForTests(Clock testClock) {
        store = null;
        clock = testClock;
    }

    private static void ensureInitialized() {
        if (store == null) throw new IllegalStateException("management state is not initialized");
    }
}
