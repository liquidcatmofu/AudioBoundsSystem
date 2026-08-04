package io.github.liquidcatmofu.abs.tts;

import io.github.liquidcatmofu.abs.tts.api.TTSProvider;
import io.github.liquidcatmofu.abs.tts.cache.TTSAudioCache;
import io.github.liquidcatmofu.abs.audio.AudioContent;
import io.github.liquidcatmofu.abs.ttsbridge.TTSBridge;
import io.github.liquidcatmofu.abs.ttsbridge.TTSEngine;
import io.github.liquidcatmofu.abs.ttsbridge.TTSParam;
import io.github.liquidcatmofu.abs.ttsbridge.TTSSynthesisRequest;
import io.github.liquidcatmofu.abs.speech.CachePolicy;
import io.github.liquidcatmofu.abs.speech.SpeechProviderCapability;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** common の {@link TTSBridge} を tts-addon の {@link TTSProviderRegistry} で実装する。 */
public class AddonTTSBridge implements TTSBridge {
    private static final int CACHE_LOCK_COUNT = 64;
    private static final Object[] CACHE_LOCKS = createCacheLocks();
    private static final long DEFAULT_DISCOVERY_TTL_NANOS = TimeUnit.SECONDS.toNanos(5);

    private final Object discoveryLock = new Object();
    private final LongSupplier nanoTime;
    private final long discoveryTtlNanos;
    private final Map<String, AvailabilitySnapshot> availabilityCache = new LinkedHashMap<>();
    private EngineSnapshot engineCache;

    public AddonTTSBridge() {
        this(System::nanoTime, DEFAULT_DISCOVERY_TTL_NANOS);
    }

    AddonTTSBridge(LongSupplier nanoTime, long discoveryTtlNanos) {
        if (discoveryTtlNanos < 1) throw new IllegalArgumentException("discoveryTtlNanos must be positive");
        this.nanoTime = nanoTime;
        this.discoveryTtlNanos = discoveryTtlNanos;
    }

    @Override
    public boolean isAvailable() {
        synchronized (discoveryLock) {
            long now = nanoTime.getAsLong();
            for (TTSProvider provider : TTSProviderRegistry.getAll()) {
                if (isProviderAvailable(provider, now)) return true;
            }
            return false;
        }
    }

    @Override
    public List<TTSEngine> listEngines() {
        synchronized (discoveryLock) {
            long now = nanoTime.getAsLong();
            if (engineCache != null && isFresh(engineCache.loadedAtNanos(), now)) {
                return engineCache.engines();
            }

            List<TTSEngine> engines = new ArrayList<>();
            for (TTSProvider provider : TTSProviderRegistry.getAll()) {
                if (!isProviderAvailable(provider, now)) continue;
                TTSEngine engine = new TTSEngine();
                engine.id = provider.getId();
                engine.name = provider.getDisplayName();
                engine.params = provider.paramSchema();
                try {
                    engine.speakers = provider.listSpeakers();
                } catch (Exception e) {
                    TTSAddon.LOGGER.warn("ABS TTS: failed to list speakers for {}", provider.getId(), e);
                }
                engines.add(engine);
            }
            engineCache = new EngineSnapshot(List.copyOf(engines), now);
            return engineCache.engines();
        }
    }

    @Override
    public byte[] synthesize(TTSSynthesisRequest request) throws Exception {
        return synthesize(request, CachePolicy.USE_OR_CREATE);
    }

    public byte[] synthesize(TTSSynthesisRequest request, CachePolicy cachePolicy) throws Exception {
        if (request == null || request.engineId == null) {
            throw new IllegalArgumentException("TTS request and engineId are required");
        }
        if (cachePolicy == null) throw new IllegalArgumentException("cachePolicy is required");
        TTSProvider provider = findProvider(request.engineId);
        if (provider == null) {
            throw new IllegalArgumentException("Unknown TTS engine: " + request.engineId);
        }
        validateRequest(provider, request);
        String cacheKey = TTSAudioCache.computeKey(
                request.engineId, request.speakerId, request.text, request.params);
        Object lock = CACHE_LOCKS[Math.floorMod(cacheKey.hashCode(), CACHE_LOCKS.length)];
        synchronized (lock) {
            if (cachePolicy.readsCache()) {
                byte[] cached = loadCached(request).orElse(null);
                if (cached != null) return cached;
            }
            if (cachePolicy == CachePolicy.CACHE_ONLY) {
                throw new IllegalStateException("synthesis cache miss");
            }

            byte[] synthesized = provider.synthesizeToOgg(request.text, request.speakerId, request.params);
            AudioContent.requireOgg(synthesized);
            if (cachePolicy.writesCache()) {
                try {
                    TTSAudioCache.save(request.engineId, request.speakerId, request.text,
                            request.params, synthesized);
                } catch (java.io.IOException e) {
                    TTSAddon.LOGGER.warn("ABS TTS: failed to cache synthesis result", e);
                }
            }
            return synthesized;
        }
    }

    public Optional<byte[]> loadCached(TTSSynthesisRequest request) {
        if (request == null || request.engineId == null) return Optional.empty();
        return TTSAudioCache.load(request.engineId, request.speakerId, request.text, request.params);
    }

    public boolean isCached(TTSSynthesisRequest request) {
        return request != null && request.engineId != null
                && TTSAudioCache.isCached(
                        request.engineId, request.speakerId, request.text, request.params);
    }

    public boolean isKnownProvider(String providerId) {
        return findProvider(providerId) != null;
    }

    public Set<SpeechProviderCapability> providerCapabilities(String providerId) {
        TTSProvider provider = findProvider(providerId);
        return provider == null ? Set.of() : Set.copyOf(provider.capabilities());
    }

    public Optional<Boolean> cachedProviderAvailability(String providerId) {
        synchronized (discoveryLock) {
            AvailabilitySnapshot cached = availabilityCache.get(providerId);
            long now = nanoTime.getAsLong();
            return cached != null && isFresh(cached.checkedAtNanos(), now)
                    ? Optional.of(cached.available()) : Optional.empty();
        }
    }

    public boolean isProviderAvailable(String providerId) {
        TTSProvider provider = findProvider(providerId);
        if (provider == null) return false;
        synchronized (discoveryLock) {
            return isProviderAvailable(provider, nanoTime.getAsLong());
        }
    }

    private void validateRequest(TTSProvider provider, TTSSynthesisRequest request) {
        if (request.speakerId == null || request.speakerId.isBlank()) {
            throw new IllegalArgumentException("speakerId must not be blank");
        }
        if (request.text == null || request.text.isBlank()) {
            throw new IllegalArgumentException("text must not be blank");
        }
        if (request.text.length() > 10_000) {
            throw new IllegalArgumentException("text exceeds 10000 characters");
        }
        if (request.params == null) {
            request.params = new HashMap<>();
            return;
        }
        if (request.params.size() > 32) {
            throw new IllegalArgumentException("too many TTS parameters");
        }

        Map<String, TTSParam> schema = new HashMap<>();
        for (TTSParam param : provider.paramSchema()) {
            schema.put(param.key, param);
        }
        for (Map.Entry<String, Double> entry : request.params.entrySet()) {
            TTSParam param = schema.get(entry.getKey());
            if (param == null) {
                throw new IllegalArgumentException("Unsupported TTS parameter: " + entry.getKey());
            }
            Double value = entry.getValue();
            if (value == null || !Double.isFinite(value) || value < param.min || value > param.max) {
                throw new IllegalArgumentException("TTS parameter out of range: " + entry.getKey());
            }
        }
    }

    private TTSProvider findProvider(String id) {
        for (TTSProvider p : TTSProviderRegistry.getAll()) {
            if (p.getId().equals(id)) return p;
        }
        return null;
    }

    private boolean isProviderAvailable(TTSProvider provider, long now) {
        AvailabilitySnapshot cached = availabilityCache.get(provider.getId());
        if (cached != null && isFresh(cached.checkedAtNanos(), now)) {
            return cached.available();
        }
        boolean available;
        try {
            available = provider.isAvailable();
        } catch (Exception e) {
            TTSAddon.LOGGER.warn("ABS TTS: failed to probe provider {}", provider.getId(), e);
            available = false;
        }
        availabilityCache.put(provider.getId(), new AvailabilitySnapshot(available, now));
        engineCache = null;
        return available;
    }

    private boolean isFresh(long loadedAtNanos, long now) {
        return now - loadedAtNanos < discoveryTtlNanos;
    }

    private static Object[] createCacheLocks() {
        Object[] locks = new Object[CACHE_LOCK_COUNT];
        for (int i = 0; i < locks.length; i++) locks[i] = new Object();
        return locks;
    }

    private record AvailabilitySnapshot(boolean available, long checkedAtNanos) {}
    private record EngineSnapshot(List<TTSEngine> engines, long loadedAtNanos) {}
}
