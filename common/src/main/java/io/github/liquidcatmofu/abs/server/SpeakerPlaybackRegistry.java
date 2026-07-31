package io.github.liquidcatmofu.abs.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class SpeakerPlaybackRegistry<K> {
    private final Map<K, Set<BlockPos>> activeSpeakers = new HashMap<>();

    synchronized void track(K key, BlockPos pos) {
        if (key == null || pos == null) return;
        activeSpeakers.computeIfAbsent(key, ignored -> new HashSet<>())
                .add(pos.immutable());
    }

    synchronized void untrack(K key, BlockPos pos) {
        if (key == null || pos == null) return;
        Set<BlockPos> positions = activeSpeakers.get(key);
        if (positions == null) return;
        positions.remove(pos);
        if (positions.isEmpty()) activeSpeakers.remove(key);
    }

    synchronized List<BlockPos> snapshot(K key) {
        Set<BlockPos> positions = activeSpeakers.get(key);
        return positions == null ? List.of() : new ArrayList<>(positions);
    }

    synchronized int trackedCount(K key) {
        Set<BlockPos> positions = activeSpeakers.get(key);
        return positions == null ? 0 : positions.size();
    }

    synchronized void clear() {
        activeSpeakers.clear();
    }
}
