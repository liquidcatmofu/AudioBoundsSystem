package io.github.liquidcatmofu.abs.client.audio;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/** Tracks ordered starts in a single server-issued scope. All access is on the client thread. */
public final class PlaybackSequence<K> {
    private final Map<K, Long> active = new HashMap<>();
    private long generation;
    private long newest;

    public void begin(long generation) {
        clear();
        this.generation = generation;
    }

    public boolean start(long generation, K key, long id) {
        if (generation != this.generation || generation <= 0 || id <= newest) return false;
        newest = id;
        active.put(key, id);
        return true;
    }

    public boolean stop(long generation, K key, long id) {
        return generation == this.generation && active.remove(key, id);
    }

    public void forget(K key) {
        active.remove(key);
    }

    public void prune(Predicate<K> expired) {
        active.keySet().removeIf(expired);
    }

    public void clear() {
        generation = 0;
        newest = 0;
        active.clear();
    }

    static boolean acceptsCompletion(Object operation, Object currentOperation, Object level, Object currentLevel) {
        return operation == currentOperation && level != null && level == currentLevel;
    }
}
