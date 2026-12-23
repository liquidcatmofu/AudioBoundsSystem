# Runtime Speech API v1

## Scope

The provider-neutral addon API is the `io.github.liquidcatmofu.abs.speech` package in ABS Core. Callers compile against Core and obtain the optional implementation from `RuntimeTtsServiceRegistry`; they do not depend on the TTS addon, a TTS Provider, FFmpeg or Minecraft loader classes.

The existing synchronous `io.github.liquidcatmofu.abs.ttsbridge` API remains unchanged. The TTS addon adapts that compatibility API to Runtime Speech on owned background workers.

## Request and result

```java
RuntimeTtsService service = RuntimeTtsServiceRegistry.get().orElseThrow();
SpeechAccessHandle access = authenticatedServerAdapter.issueAccess(
        authenticatedExecutionContext,
        new SpeechAuthorizationScope(SpeechScope.publicScope()));
SpeechRequest request = new SpeechRequest(
        SpeechRequestId.random(),
        new VoiceProfileId("voicevox/1"),
        new SpokenContent("日本橋", "ニホンバシ", Locale.JAPAN, List.of()),
        SpeechPriority.NORMAL_ANNOUNCEMENT,
        Instant.now().plusSeconds(10),
        CachePolicy.USE_OR_CREATE,
        ResolutionPolicy.standard());

CompletableFuture<SpeechResolutionResult> future = service.prepare(access, request);
```

Callers cannot construct an access handle. A server-side adapter authenticates the actual player, world object, automation or integration execution context and issues an opaque handle bound to its target scope. Handles expire after 30 seconds by default and must be obtained again for scheduled execution or cancellation; they must never be stored in NBT, JSON, jobs or integration configuration.

`prepare` never performs Provider, FFmpeg, hashing or audio registration work on the caller thread. A successful effective method contains `Optional<PreparedSpeech>`; only `UNAVAILABLE` has an empty value. `SUBTITLE_ONLY` contains a subtitle track and zero audio segments.

Each audio segment contains an ABS asset ID, full lowercase SHA-256 and estimated duration. It does not expose a filesystem path or retain audio bytes. Milestone 1 assets are immutable files under the world-scoped speech asset namespace. Catalog keys, approval state and reference-aware GC are Milestone 2 responsibilities.

## Availability

`checkAvailability(access, request)` is a bounded, authorized snapshot check. It may inspect the synthesis cache and recent Provider discovery state, but it does not make a network probe or start synthesis synchronously. A stale or absent Provider snapshot yields `UNKNOWN` unless an immediately usable authorized cache or allowed subtitle fallback makes the request `READY`.

Availability methods and deadline estimates are advisory. `prepare` rechecks Provider state and the deadline on its worker because external state can change between calls.

## Voice profiles

`VoiceProfileId` is opaque to neutral callers. The TTS addon provides a programmatic `RuntimeVoiceProfileRegistry` for named mappings to Provider, speaker, parameters and revision. Until the file-backed profile UI is added, Milestone 1 also accepts the compatibility form `providerId/speakerId` with empty parameters and revision zero. This compatibility form is not a persistence key and may be replaced by a named administrator profile without changing caller DTOs.

## Deadline behavior

The resolver estimates Provider queue, synthesis, transcode, ABS registration, transfer and client decode-start, then adds a safety margin. Provider/speaker/text-bucket observations use a persisted exponential moving average; absent observations use conservative per-stage defaults.

When live synthesis is predicted to miss `requiredBy`, the resolver chooses an allowed subtitle fallback without starting synthesis. It proceeds after the deadline only when `continueAfterDeadline` is true. `metDeadline` compares the actual resolution time with `requiredBy`.

## Cache behavior

- `USE_OR_CREATE`: read, synthesize on miss and write.
- `CACHE_ONLY`: never invoke a Provider.
- `BYPASS_READ`: synthesize without reading, then write.
- `BYPASS_WRITE`: read, but do not write after a miss.
- `NO_CACHE`: neither read nor write.

Cache policy does not override `ResolutionPolicy`. For example, `USE_OR_CREATE` cannot authorize live synthesis when live synthesis is disallowed.

Cache policy also does not grant authority. The current dynamic-synthesis cache is not an approved Catalog asset, so reading it and causing live synthesis both require `SPEECH_SYNTHESIZE`. An actor with only `SPEECH_RESOLVE_APPROVED` receives an allowed subtitle fallback until prepared approved-Catalog resolution is added.

## Priority, capacity and cancellation

The addon owns two Runtime Speech workers and accepts at most 256 queued requests by default. Queued ordering is `EMERGENCY`, `TIME_CRITICAL`, `NORMAL_ANNOUNCEMENT`, then `BACKGROUND_PREPARATION`, with FIFO ordering inside a priority.

`cancel(access, requestId)` is idempotent for an unknown or completed request. An active request may be cancelled by its submitting actor using a refreshed handle for the same scope, a scope actor with `PREPARATION_JOB_MANAGE`, or OP. Unauthorized cancellation fails without affecting the request. Authorized cancellation removes queued work or interrupts an owned worker. Provider sockets and FFmpeg retain their existing timeout and forced-termination safeguards. Cancellation never deletes a completed immutable asset. Server stop cancels outstanding work, closes the executor and clears the service registry slot.

## Manual verification commands

The commands require permission level 2. Replace `voicevox/1` with `<providerId>/<speakerId>`; speaker IDs are visible in the existing TTS WebUI.

```text
/abstts runtime availability "voicevox/1" 30 次は、日本橋です
/abstts runtime prepare "voicevox/1" 30 次は、日本橋です
/abstts runtime cancel <requestId>
```

The prepare command immediately prints its request ID and later prints the resolution method, deadline result, registered asset IDs and diagnostic codes. With a running Provider and a sufficiently long deadline, the first request should report `LIVE_DYNAMIC_SYNTHESIS`; repeating the same request should report `CACHED_DYNAMIC_SYNTHESIS`. A deliberately short deadline may report `SUBTITLE_ONLY` with `DEADLINE_RISK` without starting synthesis.

Cancellation is useful while a request is queued behind other work, a Provider is slow, or a long background preparation is no longer needed. The cyan underlined request ID in `Runtime prepare開始` copies itself to the clipboard when clicked; paste it into `cancel` before `prepare完了`. The request then reports `Runtime prepareキャンセル`. Cancellation is an idempotent best-effort signal: using an unknown or already completed ID is a harmless no-op, and a completed immutable asset is never deleted. Fast local synthesis can finish before an operator has time to enter the command.

Registered files can be inspected under the active world at `abs_cache/speech/<sha256>.ogg`. This verifies the new Runtime resolver through synthesis and ABS registration. Direct Speaker/Controller selection of `abs-speech:` IDs is not wired in Milestone 1, so in-game audible playback of these new IDs remains a later integration check. Existing WebUI synthesis and `lib:` playback continue to test the stable legacy path.

## Compatibility

The unreleased Runtime Speech signatures were intentionally revised to require `SpeechAccessHandle`; no unauthenticated compatibility overload is provided. Existing `TTSBridge` methods, WebUI routes, `TTSProvider` implementations, `LibraryTts` entries and `lib:` playback references remain supported. `TTSProvider.capabilities()` is a default method, so existing implementations remain source compatible.

## Authorization module location — 2026-12-07

The public RuntimeTtsService, SpeechAccessHandle, SpeechAuthorizationService and Registry usage above remains compatible. Generic authorization contracts and standard evaluation now reside in authorization-api and authorization-core; ABS's resource policy and compatibility facade remain in common. Production ABS loader JARs contain these classes once. The addon compiles against common and does not bundle a second API/core copy. Commit-time management reauthorization and module boundaries are documented in docs/authorization-modules.md.

## 2026-12-23 authorization connection

Runtime Speech continues to use opaque server-issued handles through `SpeechAuthorizationServiceRegistry` and `SpeechAuthorizationService`. Standard ABS mode issues handles through `DefaultSpeechAuthorizationService` with the standard editing policy; `permissions-addon` replaces it with its detailed provider. Provider decision exceptions and initialization failures are fail-closed with diagnostics; handles from a previous provider session/server start are foreign and rejected. The request/prepared-asset APIs and wire signatures are unchanged. See [authorization-addon.md](authorization-addon.md).
