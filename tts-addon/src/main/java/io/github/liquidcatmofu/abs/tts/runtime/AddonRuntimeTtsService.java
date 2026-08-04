package io.github.liquidcatmofu.abs.tts.runtime;

import io.github.liquidcatmofu.abs.authorization.AuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechAccessHandle;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationDecision;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.server.SpeechAudioAssetStore;
import io.github.liquidcatmofu.abs.speech.AvailabilityStatus;
import io.github.liquidcatmofu.abs.speech.CachePolicy;
import io.github.liquidcatmofu.abs.speech.PreparedSpeech;
import io.github.liquidcatmofu.abs.speech.PreparedSpeechSegment;
import io.github.liquidcatmofu.abs.speech.RegisteredSpeechAsset;
import io.github.liquidcatmofu.abs.speech.RuntimeTtsService;
import io.github.liquidcatmofu.abs.speech.SpeechAvailability;
import io.github.liquidcatmofu.abs.speech.SpeechDiagnostic;
import io.github.liquidcatmofu.abs.speech.SpeechProvenance;
import io.github.liquidcatmofu.abs.speech.SpeechProviderCapability;
import io.github.liquidcatmofu.abs.speech.SpeechRequest;
import io.github.liquidcatmofu.abs.speech.SpeechRequestId;
import io.github.liquidcatmofu.abs.speech.SpeechResolutionMethod;
import io.github.liquidcatmofu.abs.speech.SpeechResolutionResult;
import io.github.liquidcatmofu.abs.speech.SubtitleCue;
import io.github.liquidcatmofu.abs.speech.SubtitleTrack;
import io.github.liquidcatmofu.abs.tts.AddonTTSBridge;
import io.github.liquidcatmofu.abs.ttsbridge.TTSSynthesisRequest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Async Runtime Speech adapter over the stable synchronous TTS bridge. */
public final class AddonRuntimeTtsService implements RuntimeTtsService, AutoCloseable {
    private static final int DEFAULT_PARALLELISM = 2;
    private static final int DEFAULT_MAX_QUEUED = 256;

    private final AddonTTSBridge bridge;
    private final SpeechAssetRegistrar registrar;
    private final DeadlineEstimateSource estimates;
    private final Clock clock;
    private final SpeechAuthorizationService authorization;
    private final ThreadPoolExecutor executor;
    private final Semaphore capacity;
    private final Map<SpeechRequestId, PriorityTask> active = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicBoolean closed = new AtomicBoolean();

    public AddonRuntimeTtsService(AddonTTSBridge bridge) {
        this(bridge, SpeechAudioAssetStore::register, new RuntimeDeadlineEstimator(),
                Clock.systemUTC(), DEFAULT_PARALLELISM, DEFAULT_MAX_QUEUED,
                registeredAuthorizationService());
    }

    AddonRuntimeTtsService(AddonTTSBridge bridge, SpeechAssetRegistrar registrar,
                           DeadlineEstimateSource estimates, Clock clock,
                           int parallelism, int maxQueued,
                           SpeechAuthorizationService authorization) {
        if (bridge == null || registrar == null || estimates == null || clock == null
                || authorization == null) {
            throw new IllegalArgumentException("runtime service dependencies are required");
        }
        if (parallelism < 1 || maxQueued < 0) {
            throw new IllegalArgumentException("invalid runtime worker limits");
        }
        this.bridge = bridge;
        this.registrar = registrar;
        this.estimates = estimates;
        this.clock = clock;
        this.authorization = authorization;
        this.capacity = new Semaphore(parallelism + maxQueued);
        this.executor = new ThreadPoolExecutor(
                parallelism, parallelism, 0L, TimeUnit.MILLISECONDS,
                new PriorityBlockingQueue<>(), threadFactory(), new ThreadPoolExecutor.AbortPolicy());
    }

    @Override
    public CompletableFuture<SpeechResolutionResult> prepare(
            SpeechAccessHandle access, SpeechRequest request) {
        if (request == null) return CompletableFuture.failedFuture(new IllegalArgumentException("request is required"));
        if (closed.get()) return CompletableFuture.failedFuture(new IllegalStateException("runtime service is closed"));
        Instant now = clock.instant();
        SpeechAuthorizationDecision resolution = authorization.check(
                access, SpeechPermission.SPEECH_RESOLVE_APPROVED, now);
        if (!resolution.allowed()) return CompletableFuture.failedFuture(denied(resolution));
        SpeechActorRef actor;
        AuthorizationScope scope;
        try {
            actor = authorization.actor(access, now);
            scope = authorization.scope(access, now);
        } catch (SecurityException e) {
            return CompletableFuture.failedFuture(e);
        }
        if (!capacity.tryAcquire()) {
            return CompletableFuture.failedFuture(new RejectedExecutionException("runtime speech queue is full"));
        }

        PriorityTask task = new PriorityTask(access, actor, scope,
                request, sequence.getAndIncrement(), now);
        if (active.putIfAbsent(request.id(), task) != null) {
            capacity.release();
            return CompletableFuture.failedFuture(new IllegalArgumentException("duplicate speech request id"));
        }
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            active.remove(request.id(), task);
            capacity.release();
            task.result.completeExceptionally(e);
        }
        return task.result;
    }

    @Override
    public SpeechAvailability checkAvailability(SpeechAccessHandle access, SpeechRequest request) {
        if (request == null) throw new IllegalArgumentException("request is required");
        List<SpeechDiagnostic> diagnostics = new ArrayList<>();
        EnumSet<SpeechResolutionMethod> methods = EnumSet.noneOf(SpeechResolutionMethod.class);
        SpeechAuthorizationDecision resolution = authorization.check(
                access, SpeechPermission.SPEECH_RESOLVE_APPROVED, clock.instant());
        if (!resolution.allowed()) {
            diagnostics.add(authorizationDiagnostic(resolution));
            return new SpeechAvailability(
                    AvailabilityStatus.UNAVAILABLE, methods, Optional.empty(), diagnostics);
        }
        SpeechAuthorizationDecision synthesisPermission = authorization.check(
                access, SpeechPermission.SPEECH_SYNTHESIZE, clock.instant());
        if (!synthesisPermission.allowed()) {
            diagnostics.add(authorizationDiagnostic(synthesisPermission));
            return fallbackAvailability(request, methods, diagnostics, AvailabilityStatus.UNAVAILABLE);
        }
        RuntimeVoiceProfile profile = RuntimeVoiceProfileRegistry.resolve(request.voiceProfile()).orElse(null);
        if (profile == null) {
            diagnostics.add(SpeechDiagnostic.error("VOICE_PROFILE_UNKNOWN", "Voice profile is not configured"));
            return fallbackAvailability(request, methods, diagnostics, AvailabilityStatus.UNAVAILABLE);
        }
        if (request.resolutionPolicy().approvedManualOnly()) {
            diagnostics.add(SpeechDiagnostic.info(
                    "APPROVED_MANUAL_ONLY", "Dynamic synthesis is disabled by resolution policy"));
            return fallbackAvailability(request, methods, diagnostics, AvailabilityStatus.UNAVAILABLE);
        }

        TTSSynthesisRequest synthesis = synthesisRequest(profile, request);
        if (request.cachePolicy().readsCache()
                && request.resolutionPolicy().allows(SpeechResolutionMethod.CACHED_DYNAMIC_SYNTHESIS)
                && bridge.isCached(synthesis)) {
            methods.add(SpeechResolutionMethod.CACHED_DYNAMIC_SYNTHESIS);
            addSubtitleMethod(request, methods);
            return new SpeechAvailability(AvailabilityStatus.READY, methods,
                    Optional.of(clock.instant()), diagnostics);
        }

        boolean liveAllowed = liveAllowed(request);
        if (!liveAllowed) {
            diagnostics.add(SpeechDiagnostic.info("LIVE_SYNTHESIS_DISABLED", "Live synthesis is not allowed"));
            return fallbackAvailability(request, methods, diagnostics, AvailabilityStatus.UNAVAILABLE);
        }
        if (!bridge.isKnownProvider(profile.providerId())) {
            diagnostics.add(SpeechDiagnostic.error("PROVIDER_UNKNOWN", "Voice profile Provider is not registered"));
            return fallbackAvailability(request, methods, diagnostics, AvailabilityStatus.UNAVAILABLE);
        }

        Optional<Boolean> providerAvailability = bridge.cachedProviderAvailability(profile.providerId());
        if (providerAvailability.isEmpty()) {
            diagnostics.add(SpeechDiagnostic.warning(
                    "PROVIDER_STATE_UNKNOWN", "Provider state has not been probed recently"));
            return fallbackAvailability(request, methods, diagnostics, AvailabilityStatus.UNKNOWN);
        }
        if (!providerAvailability.get()) {
            diagnostics.add(SpeechDiagnostic.error("PROVIDER_UNAVAILABLE", "Provider is unavailable"));
            return fallbackAvailability(request, methods, diagnostics, AvailabilityStatus.UNAVAILABLE);
        }

        RuntimeDeadlineEstimator.Estimate estimate = estimates.estimate(profile, request.content().spokenText().length());
        Instant readyAt = clock.instant().plus(estimate.total());
        methods.add(SpeechResolutionMethod.LIVE_DYNAMIC_SYNTHESIS);
        addSubtitleMethod(request, methods);
        diagnostics.add(estimateDiagnostic(estimate));
        AvailabilityStatus status = readyAt.isAfter(request.requiredBy())
                ? AvailabilityStatus.DEADLINE_RISK : AvailabilityStatus.PREPARABLE;
        return new SpeechAvailability(status, methods, Optional.of(readyAt), diagnostics);
    }

    @Override
    public void cancel(SpeechAccessHandle access, SpeechRequestId requestId) {
        if (requestId == null) return;
        PriorityTask task = active.get(requestId);
        if (task == null) return;
        if (!authorization.canCancel(access, task.submittedBy, task.requestScope, clock.instant())) {
            throw new SecurityException("CANCEL_NOT_AUTHORIZED: actor cannot cancel this speech request");
        }
        task.cancel();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        active.values().forEach(PriorityTask::cancel);
        executor.shutdownNow();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private SpeechResolutionResult resolve(PriorityTask task) throws Exception {
        SpeechRequest request = task.request;
        checkCancelled(task);
        SpeechAuthorizationDecision resolution = authorization.check(
                task.access, SpeechPermission.SPEECH_RESOLVE_APPROVED, clock.instant());
        if (!resolution.allowed()) throw denied(resolution);
        RuntimeVoiceProfile profile = RuntimeVoiceProfileRegistry.resolve(request.voiceProfile()).orElse(null);
        List<SpeechDiagnostic> diagnostics = new ArrayList<>();
        if (profile == null) {
            diagnostics.add(SpeechDiagnostic.error("VOICE_PROFILE_UNKNOWN", "Voice profile is not configured"));
            return fallbackResult(request, diagnostics);
        }
        if (request.resolutionPolicy().approvedManualOnly()) {
            diagnostics.add(SpeechDiagnostic.info(
                    "APPROVED_MANUAL_ONLY", "Dynamic synthesis is disabled by resolution policy"));
            return fallbackResult(request, diagnostics);
        }

        SpeechAuthorizationDecision synthesisPermission = authorization.check(
                task.access, SpeechPermission.SPEECH_SYNTHESIZE, clock.instant());
        if (!synthesisPermission.allowed()) {
            diagnostics.add(authorizationDiagnostic(synthesisPermission));
            return fallbackResult(request, diagnostics);
        }

        TTSSynthesisRequest synthesis = synthesisRequest(profile, request);
        if (request.cachePolicy().readsCache()
                && request.resolutionPolicy().allows(SpeechResolutionMethod.CACHED_DYNAMIC_SYNTHESIS)) {
            byte[] cached = bridge.loadCached(synthesis).orElse(null);
            if (cached != null) {
                diagnostics.add(SpeechDiagnostic.info("SYNTHESIS_CACHE_HIT", "Cached synthesis was used"));
                return preparedResult(request, profile, SpeechResolutionMethod.CACHED_DYNAMIC_SYNTHESIS,
                        cached, true, diagnostics, task);
            }
            diagnostics.add(SpeechDiagnostic.info("SYNTHESIS_CACHE_MISS", "No cached synthesis was found"));
        }

        if (!liveAllowed(request)) {
            diagnostics.add(SpeechDiagnostic.info("LIVE_SYNTHESIS_DISABLED", "Live synthesis is not allowed"));
            return fallbackResult(request, diagnostics);
        }
        if (!bridge.isProviderAvailable(profile.providerId())) {
            diagnostics.add(SpeechDiagnostic.error("PROVIDER_UNAVAILABLE", "Provider is unavailable"));
            return fallbackResult(request, diagnostics);
        }

        RuntimeDeadlineEstimator.Estimate estimate = estimates.estimate(profile, request.content().spokenText().length());
        diagnostics.add(estimateDiagnostic(estimate));
        Instant predictedReadyAt = clock.instant().plus(estimate.total());
        if (predictedReadyAt.isAfter(request.requiredBy())
                && !request.resolutionPolicy().continueAfterDeadline()) {
            diagnostics.add(new SpeechDiagnostic(
                    "DEADLINE_RISK", SpeechDiagnostic.Severity.WARNING,
                    "Live synthesis is not expected to meet the deadline",
                    Map.of("estimatedReadyAt", predictedReadyAt.toString(),
                            "requiredBy", request.requiredBy().toString())));
            return fallbackResult(request, diagnostics);
        }

        checkCancelled(task);
        synthesisPermission = authorization.check(
                task.access, SpeechPermission.SPEECH_SYNTHESIZE, clock.instant());
        if (!synthesisPermission.allowed()) throw denied(synthesisPermission);
        CachePolicy livePolicy = afterCacheMiss(request.cachePolicy());
        byte[] ogg = bridge.synthesize(synthesis, livePolicy);
        checkCancelled(task);
        return preparedResult(request, profile, SpeechResolutionMethod.LIVE_DYNAMIC_SYNTHESIS,
                ogg, false, diagnostics, task);
    }

    private SpeechResolutionResult preparedResult(
            SpeechRequest request, RuntimeVoiceProfile profile, SpeechResolutionMethod method,
            byte[] ogg, boolean cacheHit, List<SpeechDiagnostic> diagnostics, PriorityTask task) throws Exception {
        long registrationStartedAt = System.nanoTime();
        RegisteredSpeechAsset asset = registrar.register(ogg);
        SpeechTimingMetrics.record(SpeechTimingStage.ABS_REGISTRATION,
                profile.providerId(), profile.speakerId(), request.content().spokenText().length(),
                Duration.ofNanos(System.nanoTime() - registrationStartedAt));
        checkCancelled(task);
        Instant resolvedAt = clock.instant();
        PreparedSpeechSegment segment = new PreparedSpeechSegment(
                asset.audioAssetId(), asset.contentHash(), asset.duration());
        PreparedSpeech speech = new PreparedSpeech(
                List.of(segment), asset.duration(), subtitleTrack(request, asset.duration()),
                new SpeechProvenance(method, profile.providerId(), cacheHit, resolvedAt,
                        Map.of("voiceProfileRevision", Integer.toString(profile.revision()))));
        return new SpeechResolutionResult(method, Optional.of(speech), diagnostics,
                !resolvedAt.isAfter(request.requiredBy()), resolvedAt);
    }

    private SpeechResolutionResult fallbackResult(SpeechRequest request, List<SpeechDiagnostic> diagnostics) {
        Instant resolvedAt = clock.instant();
        if (subtitleAllowed(request)) {
            PreparedSpeech subtitles = new PreparedSpeech(
                    List.of(), Duration.ZERO, subtitleTrack(request, Duration.ZERO),
                    new SpeechProvenance(SpeechResolutionMethod.SUBTITLE_ONLY, "", false, resolvedAt, Map.of()));
            return new SpeechResolutionResult(
                    SpeechResolutionMethod.SUBTITLE_ONLY, Optional.of(subtitles), diagnostics,
                    !resolvedAt.isAfter(request.requiredBy()), resolvedAt);
        }
        return new SpeechResolutionResult(
                SpeechResolutionMethod.UNAVAILABLE, Optional.empty(), diagnostics,
                !resolvedAt.isAfter(request.requiredBy()), resolvedAt);
    }

    private SpeechAvailability fallbackAvailability(
            SpeechRequest request, EnumSet<SpeechResolutionMethod> methods,
            List<SpeechDiagnostic> diagnostics, AvailabilityStatus otherwise) {
        if (subtitleAllowed(request)) {
            methods.add(SpeechResolutionMethod.SUBTITLE_ONLY);
            return new SpeechAvailability(
                    AvailabilityStatus.READY, methods, Optional.of(clock.instant()), diagnostics);
        }
        return new SpeechAvailability(otherwise, methods, Optional.empty(), diagnostics);
    }

    private void addSubtitleMethod(SpeechRequest request, Set<SpeechResolutionMethod> methods) {
        if (subtitleAllowed(request)) methods.add(SpeechResolutionMethod.SUBTITLE_ONLY);
    }

    private boolean subtitleAllowed(SpeechRequest request) {
        return request.resolutionPolicy().allowSubtitleOnly()
                && request.resolutionPolicy().allows(SpeechResolutionMethod.SUBTITLE_ONLY);
    }

    private boolean liveAllowed(SpeechRequest request) {
        RuntimeVoiceProfile profile = RuntimeVoiceProfileRegistry.resolve(request.voiceProfile()).orElse(null);
        return profile != null
                && bridge.providerCapabilities(profile.providerId()).contains(SpeechProviderCapability.LIVE_SYNTHESIS)
                && request.cachePolicy() != CachePolicy.CACHE_ONLY
                && request.resolutionPolicy().allowLiveSynthesis()
                && request.resolutionPolicy().allows(SpeechResolutionMethod.LIVE_DYNAMIC_SYNTHESIS);
    }

    private TTSSynthesisRequest synthesisRequest(RuntimeVoiceProfile profile, SpeechRequest request) {
        TTSSynthesisRequest synthesis = new TTSSynthesisRequest();
        synthesis.engineId = profile.providerId();
        synthesis.speakerId = profile.speakerId();
        synthesis.text = request.content().spokenText();
        synthesis.params.putAll(profile.parameters());
        return synthesis;
    }

    private CachePolicy afterCacheMiss(CachePolicy policy) {
        return switch (policy) {
            case USE_OR_CREATE, BYPASS_READ -> CachePolicy.BYPASS_READ;
            case BYPASS_WRITE, NO_CACHE -> CachePolicy.NO_CACHE;
            case CACHE_ONLY -> CachePolicy.CACHE_ONLY;
        };
    }

    private SubtitleTrack subtitleTrack(SpeechRequest request, Duration duration) {
        if (request.content().displayText().isBlank()) {
            return SubtitleTrack.empty(request.content().locale());
        }
        return new SubtitleTrack(request.content().locale(), List.of(
                new SubtitleCue(Duration.ZERO, duration, request.content().displayText())));
    }

    private SpeechDiagnostic estimateDiagnostic(RuntimeDeadlineEstimator.Estimate estimate) {
        return new SpeechDiagnostic(
                "DEADLINE_ESTIMATE", SpeechDiagnostic.Severity.INFO,
                "Estimated end-to-end speech preparation time",
                Map.of("estimatedMillis", Long.toString(estimate.total().toMillis()),
                        "safetyMarginMillis", Long.toString(estimate.safetyMargin().toMillis()),
                        "source", estimate.hasMeasuredStage() ? "measured-and-default" : "conservative-default"));
    }

    private SpeechDiagnostic authorizationDiagnostic(SpeechAuthorizationDecision decision) {
        return SpeechDiagnostic.warning(decision.code(), decision.message());
    }

    private SecurityException denied(SpeechAuthorizationDecision decision) {
        return new SecurityException(decision.code() + ": " + decision.message());
    }

    private static SpeechAuthorizationService registeredAuthorizationService() {
        return SpeechAuthorizationServiceRegistry.delegating();
    }

    private void checkCancelled(PriorityTask task) {
        if (task.cancelled.get() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("speech request was cancelled");
        }
    }

    private ThreadFactory threadFactory() {
        AtomicLong ids = new AtomicLong();
        return runnable -> {
            Thread thread = new Thread(runnable, "abs-runtime-speech-" + ids.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    private final class PriorityTask implements Runnable, Comparable<PriorityTask> {
        private final SpeechAccessHandle access;
        private final SpeechActorRef submittedBy;
        private final AuthorizationScope requestScope;
        private final SpeechRequest request;
        private final long sequenceNumber;
        private final Instant submittedAt;
        private final CompletableFuture<SpeechResolutionResult> result = new CompletableFuture<>();
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private volatile Thread runner;

        private PriorityTask(SpeechAccessHandle access, SpeechActorRef submittedBy,
                             AuthorizationScope requestScope, SpeechRequest request,
                             long sequenceNumber, Instant submittedAt) {
            this.access = access;
            this.submittedBy = submittedBy;
            this.requestScope = requestScope;
            this.request = request;
            this.sequenceNumber = sequenceNumber;
            this.submittedAt = submittedAt;
        }

        @Override
        public void run() {
            runner = Thread.currentThread();
            RuntimeVoiceProfile profile = RuntimeVoiceProfileRegistry.resolve(request.voiceProfile()).orElse(null);
            if (profile != null) {
                SpeechTimingMetrics.record(SpeechTimingStage.PROVIDER_QUEUE,
                        profile.providerId(), profile.speakerId(), request.content().spokenText().length(),
                        Duration.between(submittedAt, clock.instant()).abs());
            }
            try {
                if (!cancelled.get()) result.complete(resolve(this));
            } catch (CancellationException e) {
                result.cancel(false);
            } catch (SecurityException e) {
                result.completeExceptionally(e);
            } catch (Throwable e) {
                if (subtitleAllowed(request)) {
                    result.complete(fallbackResult(request, List.of(
                            SpeechDiagnostic.error("SYNTHESIS_FAILED", "Speech preparation failed"))));
                } else {
                    result.completeExceptionally(e);
                }
            } finally {
                runner = null;
                active.remove(request.id(), this);
                capacity.release();
            }
        }

        private void cancel() {
            if (!cancelled.compareAndSet(false, true)) return;
            result.cancel(false);
            Thread running = runner;
            if (running != null) running.interrupt();
            if (executor.remove(this)) {
                active.remove(request.id(), this);
                capacity.release();
            }
        }

        @Override
        public int compareTo(PriorityTask other) {
            int priority = Integer.compare(other.request.priority().ordinal(), request.priority().ordinal());
            return priority != 0 ? priority : Long.compare(sequenceNumber, other.sequenceNumber);
        }
    }
}
