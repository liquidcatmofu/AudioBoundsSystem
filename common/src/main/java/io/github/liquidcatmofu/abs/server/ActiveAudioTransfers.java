package io.github.liquidcatmofu.abs.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class ActiveAudioTransfers {
    enum StartResult {
        STARTED(false),
        BUSY(true),
        DUPLICATE(false);

        private final boolean retryable;

        StartResult(boolean retryable) {
            this.retryable = retryable;
        }

        boolean retryable() {
            return retryable;
        }
    }

    private final TransferConcurrencyLimiter limiter;
    private final Map<UUID, UUID> byToken = new HashMap<>();

    ActiveAudioTransfers(int globalLimit, int playerLimit) {
        limiter = new TransferConcurrencyLimiter(globalLimit, playerLimit);
    }

    synchronized StartResult start(UUID token, UUID playerUuid) {
        if (byToken.containsKey(token)) return StartResult.DUPLICATE;
        if (!limiter.tryAcquire(playerUuid)) return StartResult.BUSY;
        byToken.put(token, playerUuid);
        return StartResult.STARTED;
    }

    synchronized boolean isActive(UUID token, UUID playerUuid) {
        return playerUuid.equals(byToken.get(token));
    }

    synchronized void finish(UUID token, UUID playerUuid) {
        if (byToken.remove(token, playerUuid)) {
            limiter.release(playerUuid);
        }
    }

    synchronized void disconnect(UUID playerUuid) {
        byToken.entrySet().removeIf(entry -> playerUuid.equals(entry.getValue()));
        limiter.releaseAll(playerUuid);
    }

    synchronized void clear() {
        byToken.clear();
        limiter.clear();
    }
}
