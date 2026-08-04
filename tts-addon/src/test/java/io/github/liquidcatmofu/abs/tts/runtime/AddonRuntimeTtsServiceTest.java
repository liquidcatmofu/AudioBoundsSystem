package io.github.liquidcatmofu.abs.tts.runtime;

import io.github.liquidcatmofu.abs.authorization.AuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechAccessHandle;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationDecision;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationService;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.speech.AvailabilityStatus;
import io.github.liquidcatmofu.abs.speech.CachePolicy;
import io.github.liquidcatmofu.abs.speech.RegisteredSpeechAsset;
import io.github.liquidcatmofu.abs.speech.ResolutionPolicy;
import io.github.liquidcatmofu.abs.speech.SpeechPriority;
import io.github.liquidcatmofu.abs.speech.SpeechProviderCapability;
import io.github.liquidcatmofu.abs.speech.SpeechRequest;
import io.github.liquidcatmofu.abs.speech.SpeechRequestId;
import io.github.liquidcatmofu.abs.speech.SpeechResolutionMethod;
import io.github.liquidcatmofu.abs.speech.SpokenContent;
import io.github.liquidcatmofu.abs.speech.VoiceProfileId;
import io.github.liquidcatmofu.abs.tts.AddonTTSBridge;
import io.github.liquidcatmofu.abs.ttsbridge.TTSSynthesisRequest;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AddonRuntimeTtsServiceTest {
    private static final Instant NOW = Instant.parse("2026-08-04T00:00:00Z");
    private static final String HASH = "0".repeat(64);
    private static final SpeechAuthorizationService AUTHORIZATION = new AllowAllAuthorizationService();

    @Test
    void resolvesCachedSynthesisAndRegistersALightweightAssetReference() throws Exception {
        FakeBridge bridge = new FakeBridge();
        bridge.cached = "OggS-cached".getBytes(StandardCharsets.UTF_8);
        try (AddonRuntimeTtsService service = service(bridge, Duration.ofSeconds(5), 1, 4)) {
            var result = service.prepare(access(), request("cached", NOW.plusSeconds(30), policy(true, false)))
                    .get(5, TimeUnit.SECONDS);

            assertEquals(SpeechResolutionMethod.CACHED_DYNAMIC_SYNTHESIS, result.method());
            assertTrue(result.metDeadline());
            assertEquals("abs-speech:test", result.speech().orElseThrow()
                    .segments().get(0).audioAssetId());
            assertTrue(result.speech().orElseThrow().provenance().cacheHit());
            assertEquals(0, bridge.synthesisCalls);
        }
    }

    @Test
    void fallsBackToSubtitlesWhenLiveSynthesisRisksTheDeadline() throws Exception {
        FakeBridge bridge = new FakeBridge();
        try (AddonRuntimeTtsService service = service(bridge, Duration.ofSeconds(20), 1, 4)) {
            var result = service.prepare(access(), request("risk", NOW.plusSeconds(1), policy(true, false)))
                    .get(5, TimeUnit.SECONDS);

            assertEquals(SpeechResolutionMethod.SUBTITLE_ONLY, result.method());
            assertTrue(result.speech().orElseThrow().segments().isEmpty());
            assertEquals(0, bridge.synthesisCalls);
            assertTrue(result.diagnostics().stream().anyMatch(d -> "DEADLINE_RISK".equals(d.code())));
        }
    }

    @Test
    void continuesLiveSynthesisAfterTheDeadlineOnlyWhenPolicyAllowsIt() throws Exception {
        FakeBridge bridge = new FakeBridge();
        try (AddonRuntimeTtsService service = service(bridge, Duration.ofSeconds(20), 1, 4)) {
            var result = service.prepare(access(), request("late", NOW.minusSeconds(1), policy(false, true)))
                    .get(5, TimeUnit.SECONDS);

            assertEquals(SpeechResolutionMethod.LIVE_DYNAMIC_SYNTHESIS, result.method());
            assertFalse(result.metDeadline());
            assertEquals(1, bridge.synthesisCalls);
        }
    }

    @Test
    void returnsUnavailableWhenNeitherProviderNorSubtitleFallbackCanResolve() throws Exception {
        FakeBridge bridge = new FakeBridge();
        bridge.providerAvailable = false;
        try (AddonRuntimeTtsService service = service(bridge, Duration.ofSeconds(1), 1, 4)) {
            var result = service.prepare(access(), request("unavailable", NOW.plusSeconds(30), policy(false, false)))
                    .get(5, TimeUnit.SECONDS);

            assertEquals(SpeechResolutionMethod.UNAVAILABLE, result.method());
            assertTrue(result.speech().isEmpty());
            assertTrue(result.diagnostics().stream()
                    .anyMatch(diagnostic -> "PROVIDER_UNAVAILABLE".equals(diagnostic.code())));
        }
    }

    @Test
    void reportsDeadlineRiskWithoutProbingTheProviderSynchronously() {
        FakeBridge bridge = new FakeBridge();
        bridge.cachedAvailability = Optional.of(true);
        try (AddonRuntimeTtsService service = service(bridge, Duration.ofSeconds(20), 1, 4)) {
            var availability = service.checkAvailability(
                    access(), request("availability", NOW.plusSeconds(1), policy(false, false)));

            assertEquals(AvailabilityStatus.DEADLINE_RISK, availability.status());
            assertTrue(availability.availableMethods().contains(
                    SpeechResolutionMethod.LIVE_DYNAMIC_SYNTHESIS));
            assertEquals(0, bridge.availabilityProbes);
        }
    }

    @Test
    void reportsUnknownWhenNoRecentProviderProbeExists() {
        FakeBridge bridge = new FakeBridge();
        try (AddonRuntimeTtsService service = service(bridge, Duration.ofSeconds(1), 1, 4)) {
            var availability = service.checkAvailability(
                    access(), request("unknown", NOW.plusSeconds(30), policy(false, false)));

            assertEquals(AvailabilityStatus.UNKNOWN, availability.status());
            assertTrue(availability.availableMethods().isEmpty());
            assertEquals(0, bridge.availabilityProbes);
        }
    }

    @Test
    void resolveOnlyActorCannotUseDynamicCacheOrCauseLiveSynthesis() throws Exception {
        FakeBridge bridge = new FakeBridge();
        bridge.cached = "OggS-unreviewed-cache".getBytes(StandardCharsets.UTF_8);
        SpeechAuthorizationService resolveOnly = new FixedAuthorizationService(true, false, true);
        try (AddonRuntimeTtsService service = service(
                bridge, Duration.ofSeconds(1), 1, 4, resolveOnly)) {
            var result = service.prepare(null,
                    request("viewer", NOW.plusSeconds(30), policy(true, false)))
                    .get(5, TimeUnit.SECONDS);

            assertEquals(SpeechResolutionMethod.SUBTITLE_ONLY, result.method());
            assertEquals(0, bridge.synthesisCalls);
            assertTrue(result.diagnostics().stream()
                    .anyMatch(diagnostic -> "PERMISSION_DENIED".equals(diagnostic.code())));
        }
    }

    @Test
    void prepareFailsClosedWhenApprovedResolutionIsNotAuthorized() {
        FakeBridge bridge = new FakeBridge();
        SpeechAuthorizationService denied = new FixedAuthorizationService(false, false, false);
        try (AddonRuntimeTtsService service = service(
                bridge, Duration.ofSeconds(1), 1, 4, denied)) {
            var future = service.prepare(null,
                    request("denied", NOW.plusSeconds(30), policy(true, false)));

            CompletionException error = assertThrows(CompletionException.class, future::join);
            assertTrue(error.getCause() instanceof SecurityException);
            assertEquals(0, bridge.synthesisCalls);
        }
    }

    @Test
    void cancellationInterruptsOwnedWorkAndCancelsTheFuture() throws Exception {
        FakeBridge bridge = new FakeBridge();
        bridge.block = true;
        try (AddonRuntimeTtsService service = service(bridge, Duration.ofMillis(1), 1, 4)) {
            SpeechRequest request = request("cancel", NOW.plusSeconds(30), policy(false, true));
            var future = service.prepare(access(), request);
            assertTrue(bridge.entered.await(5, TimeUnit.SECONDS));

            service.cancel(access(), request.id());

            assertTrue(future.isCancelled());
            bridge.release.countDown();
        }
    }

    @Test
    void queuedEmergencyWorkRunsBeforeBackgroundWork() throws Exception {
        FakeBridge bridge = new FakeBridge();
        bridge.blockFirst = true;
        try (AddonRuntimeTtsService service = service(bridge, Duration.ofMillis(1), 1, 4)) {
            var first = service.prepare(access(), request(
                    "first", SpeechPriority.NORMAL_ANNOUNCEMENT, NOW.plusSeconds(30), policy(false, true)));
            assertTrue(bridge.entered.await(5, TimeUnit.SECONDS));
            var background = service.prepare(access(), request(
                    "background", SpeechPriority.BACKGROUND_PREPARATION, NOW.plusSeconds(30), policy(false, true)));
            var emergency = service.prepare(access(), request(
                    "emergency", SpeechPriority.EMERGENCY, NOW.plusSeconds(30), policy(false, true)));

            bridge.release.countDown();
            first.get(5, TimeUnit.SECONDS);
            emergency.get(5, TimeUnit.SECONDS);
            background.get(5, TimeUnit.SECONDS);

            assertEquals(List.of("first", "emergency", "background"), bridge.order);
        }
    }

    @Test
    void rejectsWorkBeyondTheConfiguredRunningAndQueueCapacity() throws Exception {
        FakeBridge bridge = new FakeBridge();
        bridge.block = true;
        try (AddonRuntimeTtsService service = service(bridge, Duration.ofMillis(1), 1, 0)) {
            SpeechRequest firstRequest = request("first", NOW.plusSeconds(30), policy(false, true));
            var first = service.prepare(access(), firstRequest);
            assertTrue(bridge.entered.await(5, TimeUnit.SECONDS));
            var rejected = service.prepare(
                    access(), request("second", NOW.plusSeconds(30), policy(false, true)));

            CompletionException error = assertThrows(CompletionException.class, rejected::join);
            assertTrue(error.getCause() instanceof RejectedExecutionException);
            service.cancel(access(), firstRequest.id());
            bridge.release.countDown();
        }
    }

    private AddonRuntimeTtsService service(
            FakeBridge bridge, Duration estimate, int parallelism, int maxQueued) {
        return service(bridge, estimate, parallelism, maxQueued, AUTHORIZATION);
    }

    private AddonRuntimeTtsService service(
            FakeBridge bridge, Duration estimate, int parallelism, int maxQueued,
            SpeechAuthorizationService authorization) {
        SpeechAssetRegistrar registrar = bytes -> new RegisteredSpeechAsset(
                "abs-speech:test", HASH, Duration.ofSeconds(1));
        DeadlineEstimateSource estimates = (profile, textLength) ->
                new RuntimeDeadlineEstimator.Estimate(estimate, Duration.ZERO, Map.of());
        return new AddonRuntimeTtsService(
                bridge, registrar, estimates, Clock.fixed(NOW, ZoneOffset.UTC),
                parallelism, maxQueued, authorization);
    }

    private static SpeechAccessHandle access() {
        return AUTHORIZATION.issueOperatorHandle(
                new SpeechActorRef(SpeechActorType.SYSTEM, "test", "runtime"),
                GlobalAuthorizationScope.INSTANCE, NOW);
    }

    private SpeechRequest request(String text, Instant deadline, ResolutionPolicy policy) {
        return request(text, SpeechPriority.NORMAL_ANNOUNCEMENT, deadline, policy);
    }

    private SpeechRequest request(
            String text, SpeechPriority priority, Instant deadline, ResolutionPolicy policy) {
        return new SpeechRequest(
                SpeechRequestId.random(), new VoiceProfileId("fake/speaker"),
                new SpokenContent(text, text, Locale.JAPAN, List.of()),
                priority, deadline, CachePolicy.USE_OR_CREATE, policy);
    }

    private ResolutionPolicy policy(boolean subtitles, boolean continueAfterDeadline) {
        EnumSet<SpeechResolutionMethod> methods = EnumSet.of(
                SpeechResolutionMethod.CACHED_DYNAMIC_SYNTHESIS,
                SpeechResolutionMethod.LIVE_DYNAMIC_SYNTHESIS);
        if (subtitles) methods.add(SpeechResolutionMethod.SUBTITLE_ONLY);
        return new ResolutionPolicy(
                methods, false, subtitles, true, continueAfterDeadline, false, 4);
    }

    private static final class FakeBridge extends AddonTTSBridge {
        private byte[] cached;
        private Optional<Boolean> cachedAvailability = Optional.empty();
        private int synthesisCalls;
        private int availabilityProbes;
        private boolean block;
        private boolean blockFirst;
        private boolean providerAvailable = true;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final List<String> order = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public Optional<byte[]> loadCached(TTSSynthesisRequest request) {
            return Optional.ofNullable(cached);
        }

        @Override
        public boolean isCached(TTSSynthesisRequest request) {
            return cached != null;
        }

        @Override
        public boolean isKnownProvider(String providerId) {
            return true;
        }

        @Override
        public Set<SpeechProviderCapability> providerCapabilities(String providerId) {
            return Set.of(SpeechProviderCapability.LIVE_SYNTHESIS);
        }

        @Override
        public Optional<Boolean> cachedProviderAvailability(String providerId) {
            return cachedAvailability;
        }

        @Override
        public boolean isProviderAvailable(String providerId) {
            availabilityProbes++;
            return providerAvailable;
        }

        @Override
        public byte[] synthesize(TTSSynthesisRequest request, CachePolicy cachePolicy) throws Exception {
            synthesisCalls++;
            order.add(request.text);
            boolean shouldBlock = block || (blockFirst && synthesisCalls == 1);
            if (shouldBlock) {
                entered.countDown();
                release.await();
            }
            return ("OggS-" + request.text).getBytes(StandardCharsets.UTF_8);
        }
    }

    private static class FixedAuthorizationService implements SpeechAuthorizationService {
        private final SpeechActorRef actor = new SpeechActorRef(
                SpeechActorType.SYSTEM, "test", "runtime");
        private final boolean resolve;
        private final boolean synthesize;
        private final boolean cancel;

        private FixedAuthorizationService(boolean resolve, boolean synthesize, boolean cancel) {
            this.resolve = resolve;
            this.synthesize = synthesize;
            this.cancel = cancel;
        }

        @Override
        public SpeechAccessHandle issueHandle(SpeechActorRef actor, AuthorizationScope scope, Instant now) {
            return null;
        }

        @Override
        public SpeechAccessHandle issueOperatorHandle(
                SpeechActorRef actor, AuthorizationScope scope, Instant now) {
            return null;
        }

        @Override
        public SpeechAuthorizationDecision check(
                SpeechAccessHandle access, SpeechPermission permission, Instant now) {
            boolean allowed = switch (permission) {
                case SPEECH_RESOLVE_APPROVED -> resolve;
                case SPEECH_SYNTHESIZE -> synthesize;
                default -> true;
            };
            return allowed ? SpeechAuthorizationDecision.allow()
                    : SpeechAuthorizationDecision.deny("PERMISSION_DENIED", "Denied by test authorization");
        }

        @Override
        public SpeechActorRef actor(SpeechAccessHandle access, Instant now) {
            return actor;
        }

        @Override
        public AuthorizationScope scope(SpeechAccessHandle access, Instant now) {
            return GlobalAuthorizationScope.INSTANCE;
        }

        @Override
        public boolean canCancel(SpeechAccessHandle access, SpeechActorRef submittedBy,
                                 AuthorizationScope requestScope, Instant now) {
            return cancel;
        }
    }

    private static final class AllowAllAuthorizationService extends FixedAuthorizationService {
        private AllowAllAuthorizationService() {
            super(true, true, true);
        }
    }
}
