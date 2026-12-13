package io.github.liquidcatmofu.abs.server;

import net.minecraft.core.BlockPos;

import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class TokenStore {
    static final long EXPIRY_MS = 60_000L;
    private static final ConcurrentHashMap<UUID, TokenEntry> store = new ConcurrentHashMap<>();

    record Grant(Path file, BlockPos speaker, long sessionId, String hash) {}
    private record TokenEntry(Grant grant, UUID playerUuid, long expiryMs) {}

    static UUID generate(BlockPos speaker, SpeakerPlaybackSession session, UUID player) {
        return generate(new Grant(session.path(), speaker.immutable(), session.id(), session.hash()),
                player, System.currentTimeMillis());
    }

    static UUID generate(Grant grant, UUID playerUuid, long nowMs) {
        if (grant.file() == null || playerUuid == null) throw new IllegalArgumentException("Audio token requires file and player");
        purgeExpired(nowMs);
        UUID token = UUID.randomUUID();
        store.put(token, new TokenEntry(grant, playerUuid, nowMs + EXPIRY_MS));
        return token;
    }

    static Optional<Grant> claim(UUID token, UUID playerUuid, long nowMs) {
        if (token == null || playerUuid == null) return Optional.empty();
        TokenEntry entry = store.get(token);
        if (entry == null || !playerUuid.equals(entry.playerUuid())) return Optional.empty();
        if (!store.remove(token, entry) || nowMs > entry.expiryMs()) {
            return Optional.empty();
        }
        return Optional.of(entry.grant());
    }

    public static void clear() {
        store.clear();
    }

    static void discard(UUID token, UUID playerUuid) {
        if (token == null || playerUuid == null) return;
        TokenEntry entry = store.get(token);
        if (entry != null && playerUuid.equals(entry.playerUuid())) store.remove(token, entry);
    }

    static void discardAll(UUID playerUuid) {
        if (playerUuid == null) return;
        store.entrySet().removeIf(entry -> playerUuid.equals(entry.getValue().playerUuid()));
    }

    private static void purgeExpired(long nowMs) {
        store.entrySet().removeIf(e -> nowMs > e.getValue().expiryMs());
    }
}
