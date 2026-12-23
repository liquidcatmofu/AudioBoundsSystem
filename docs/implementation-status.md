# ABS / TTS Addon Implementation Status

## Static Library on normal servers

Web RPC, in-game paths and block execution enforce the [static folder contract](static-audio-authorization.md). Registration and resynthesis require a verified playback generation. Previews check READ and the cached file hash. See [acceptance results and limitations](static-library-acceptance.md). Permissions use the existing directory snapshot and the ABS folder policy. Media publication is ordered with management transactions. Only empty leaf folders can be detached. Recursive deletion remains disabled because multi-directory recovery is unresolved. See [the behavior and limits](static-audio-authorization.md) and [verification](testing.md#static-library-cd1d2-review). CONFIGURE alone can read only the permission projection for a known ID. Audio deregistration commits before best-effort source cleanup. [D3](static-library-d3-design.md) implements independent root IDs, authenticated change requests, bilateral consent, separate OP recovery and ManagementState v2 with pending-decision replay. See [D3 verification](testing.md#static-library-d3-implementation). E and F add shared save checks, owner-based execution and reauthorization of new deliveries. Playback starts reuse registration metadata. The static M guard checks pending decisions and folder associations on attempted retirement. Other domains still block retirement. See [E/F verification](testing.md#static-library-ef-review).

## Static Library B2 review — 2026-12-13 (historical)

A, B1 and B2 implement the [approved resource contract](static-audio-authorization.md) through pure class selection and versioned folder storage. This checkpoint preceded C/D1/D2 approval.

Unversioned folders, allowedPlayers and unknown versions are rejected with diagnostics. There is no migration. Root-level static cache sweeping is suspended to avoid deleting files referenced by rejected folders. Dynamic Speech asset maintenance remains separate. The earlier feature inventory and Phase 5/6 playback results describe the pre-B2 baseline. See the [B2 verification record](testing.md#static-library-b2-review) for that checkpoint.

## Post-Phase 6 status — 2026-12-13

Audited origin/main `e303c3f`. See the [current feature and evidence matrix, authorization gaps and proposed work](post-phase6-audit.md). E2E Phase 6 is complete. Dynamic Speech Milestone 2.5 remains partial. Milestones 0–2 below record their own delivery boundaries. The historical Milestone 0 gap list is superseded by the later sections.

The latest recorded pre-merge Java 17 build and Forge GameTest passed. Both loaders passed the Linux Phase 5 suite and the four Linux PCM suites, with separate Windows Bounds confirmation. These runs cover selected client paths, not every release acceptance item.

## Authorization module extraction — 2026-12-07

Implemented and unit-tested; Forge headless integration tested. Interactive acceptance was outside this extraction checkpoint. This is a scoped update to the older audit below.

- Eight projects now build: existing six plus Java 17 authorization-api/core. Main dependencies are API → JDK, core → API + JDK, ABS common → API/core. verifyIsolation rejects loader plugins and reverse/external main dependencies in the pure modules.
- Public permission/scope/state/capability contracts and standard organization/grant/authorization logic are extracted. Six generic public types retain their old qualified names for compatibility. ABS speech policies and world-object behavior remain common-owned. The existing registry assembles lifecycle-bound management/reference contracts.
- Existing management-state schema/version/path and enum strings remain unchanged. The adapter updates authorization fields on the latest unified content. Catalog/dictionary invalidation and transfer/NBT recovery retain their original atomic boundaries.
- The explicitly approved race correction reauthorizes on commit content and rejects stale transitions before success audit/revision. Exact ordinary legacy/new decisions remain covered by the frozen test-only oracle.
- Final Java 17 clean test build: 276 tests (API 3, core 7, common 229, addon 37), no failures/errors/skips. Forge GameTest: all six required tests passed. Pure-module-only compilation/tests and classpath isolation checks passed. JAR inspection confirms 25 authorization classes once in each ABS artifact and none in addon artifacts.
- Initial development GameTest failed to find the moved API type in Forge's split module layer. common now assembles pure outputs for both development and production; the loader transforms bundle that artifact once. The corrected GameTest passed after a fresh full build.
- Current contracts/limitations: docs/authorization-modules.md. Command/log/commit evidence and manual gaps: docs/authorization-extraction-verification.md. No independent Mod distribution, external permission provider or storage migration was implemented.

## Audit basis

This document records what is present in the repository and what was verified during development. A successful build proves compilation, packaging and automated-test behavior only. The Phase 5 and 6 records distinguish automated real-client observations from manual acceptance.

Historical inventory terms were: **Verified working** for explicitly reported manual runtime success, **Implemented but untested** for complete code without runtime confirmation, **Partial** for an incomplete supported path, and **Missing** when no implementation exists.

## Dynamic Speech Milestone 0 audit (historical)

Milestone 0 is documentation and boundary analysis only. No Runtime Speech, Catalog, Inventory, Manual Provider or Production Pack implementation is claimed here. The audit was performed at `d682b05`, which is one commit after the requested stable baseline `90ddd5d`. The intervening commit changes Audio Controller stop controls and does not change the audited TTS, FFmpeg, library or cache boundaries.

### Existing vertical path

```text
Browser WebUI
  -> loopback ClientWebServer
  -> bounded Minecraft Web RPC
  -> WebRpcService four-thread request worker
  -> LibraryApiHandler
  -> synchronous TTSBridge v1
  -> AddonTTSBridge
  -> TTSAudioCache lookup
  -> TTSProvider / VoiceVoxCompatibleProvider
  -> Core FfmpegTranscoder through addon adapter
  -> LibraryTts.create or update
  -> abs_library metadata + abs_cache playable Ogg
  -> lib:<folder>/tts/<entry> LibraryRef
  -> SpeakerBlockEntity / AudioTransferService / client content cache
```

Web synthesis is not executed on the Minecraft main thread: completed Web RPC bodies are dispatched to the owned four-thread request-worker pool. `LibraryApiHandler` additionally limits concurrent synthesis calls to two. The bridge and Provider APIs themselves remain synchronous, so new runtime callers must not call them directly from the main thread.

### Boundary inventory

| Boundary | Current implementation | Reuse decision | Gap for accepted contract |
|---|---|---|---|
| WebUI synthesis | `TtsApiHandler`, `LibraryApiHandler`, existing `webui/app.js` | Preserve routes and behavior; add screens/routes incrementally | no Runtime Speech, inventory, manual production or coverage endpoints |
| Core/addon API | `TTSBridge`, registry and mutable DTOs in `common/.../ttsbridge` | Preserve as v1 compatibility adapter | synchronous full `byte[]`; no deadline, diagnostics, cancellation or availability model |
| Provider API | `TTSProvider`; five `VoiceVoxCompatibleProvider` registrations | Reuse live synthesis and schemas through adapters | no capability set, background/batch/manual operations or timing observations |
| Provider execution | bounded `HttpURLConnection`; 0.5–60 second stage timeouts | Reuse endpoint/error handling | no queue estimate, request cancellation handle or deadline policy |
| FFmpeg | addon compatibility adapter delegates to Core `FfmpegTranscoder`; 90-second timeout and forced termination | Reuse Core process execution and deterministic Ogg profile | returns full bytes; no job progress or measured transcode estimate |
| Synthesis cache | addon `TTSAudioCache`, full request key, 128 MiB LRU, per-key striped locks | Reuse for legacy and cached dynamic synthesis | key lacks new Provider/profile/revision/locale/policy fields and NFC canonical schema |
| Library duplicate lookup | `LibraryTts.findByRequest` compares engine/speaker/text/params in one folder | Preserve existing WebUI semantics | not a global Speech Catalog and has no revision/status/origin |
| ABS registration | `LibraryTts.synthesize`, `LibraryAudio.importAudio`, `AtomicFiles`, `ServerAudioCache` | Reuse validation/transcode/atomic-file primitives | UUID-plus-hash filename, item commit, and mutable update cannot provide pack snapshot atomicity |
| Playback reference | `BlockLibrary` authorizes and resolves `lib:` metadata to Ogg path and content hash | Reuse delivery/playback machinery | no lightweight multi-segment prepared-speech service contract |
| Server asset GC | `LibraryCacheMaintenance` runs Catalog-aware speech cleanup | Preserve its lifecycle | Static sweeping is disabled until every reference can be proven safe |
| Client cache | full Ogg SHA-256 key, 128 MiB LRU, verified atomic writes | Reuse without identity changes | deadline transfer/decode observations are not fed back to a resolver |
| Sequences | library `SequenceEntry`/`SequenceStep` with tick delays | Reuse concepts only | mutable DTOs and library refs are not the neutral `SpeechPlan` contract |
| Persistence | world `abs_library`, `abs_cache`; machine `abs-tts.toml` | Preserve existing data | no speech Catalog, dictionary, inventory, reports or schema-versioned snapshots |
| Lifecycle | Core starts/stops Web RPC, transfer, FFmpeg check and cache maintenance | Extend owned lifecycle | addon synthesis cache has initialization but no runtime speech scheduler/service lifecycle |

### Accepted target contracts not present in code

At Milestone 0 the following were **Missing**: `RuntimeTtsService`, `SpeechResolutionResult`, `PreparedSpeech`, `SpeechAvailability`, `CachePolicy`, `ResolutionPolicy`, provider capability enumeration, `SpeechRequirement`, canonical `SpeechAssetKey`, Speech Catalog, pronunciation dictionary/revisions, preparation scheduler, strict/effective Coverage, Manual Provider, safe Production Pack export/import and both import modes.

`ReviewStatus` and the separated `SpeechAssetStatus`, `ManualProductionStatus` and `SpeechAssetOrigin` were also missing. Existing `TtsEntry` has only synthesis inputs, cache reference, content hash, duration and creator timestamps.

### Contract choices made in Milestone 0

- `SpeechResolutionResult` uses `Optional<PreparedSpeech>`. Optional is already the repository's standard representation for absence; no sealed-result convention exists.
- Neutral speech contracts belong in ABS Core. The implementation and Provider adapters belong in the TTS addon. `AnnouncementPlan` remains transit-side and the compiler consumes `Collection<SpeechRequirement>`.
- Persistence identity is lowercase SHA-256 of the exact canonical UTF-8/NFC named-field JSON defined by ADR-020. Human display paths never determine identity.
- Production import adds an immutable content-addressed Core asset seam and atomically replaces one Catalog snapshot. It does not reuse mutable `LibraryTts.update` for pack transactions.
- `ATOMIC_PACK` is default. Explicit administrator-selected `BEST_EFFORT_ITEMS` commits all successes together and reports failures.
- Unreferenced immutable assets after failed Catalog commit are permitted and reclaimed by Catalog-aware GC.
- Deadline estimates are per-stage, measured/defaulted and diagnostic. Strict-deadline live work with `UNKNOWN` estimate is rejected unless policy explicitly allows optimistic execution.
- Coverage reports strict, effective and raw file-count views with requirement-provided categories, weights and importance.

### Destructive-change assessment

No destructive public API change is required. `TTSBridge` v1, existing routes, `TTSProvider`, `LibraryTts`, `LibraryRef` and legacy storage remain operational. New APIs and adapters are additive. The new immutable asset store and Catalog require Core additions, but not replacement or migration of existing library entries.

Static Library re-synthesis verifies the new Ogg before replacing the entry and retains the previous generation. A single-entry commit cannot provide a Catalog transaction.

### Milestone 0 open implementation risks

- The bridge and FFmpeg seams still materialize complete audio in memory. Milestone 1 bounds that work to owned workers and removes bytes from the public result after registration; a path/stream-oriented internal seam should still be additive when introduced.
- Static registries (`TTSBridgeRegistry`, `TTSProviderRegistry`) have no reset/unload contract. Runtime service lifecycle must be independently start/stop safe.
- Current Provider cancellation is limited to thread interruption, connection timeouts and eventual process termination; a reliable per-request cancellation handle does not exist.
- Gson does not by itself guarantee the accepted canonical identity format. Identity serialization needs a dedicated writer and golden tests.
- Current orphan maintenance intentionally ignores the nested TTS synthesis cache. Catalog asset GC needs an explicit namespace and reference scan so it cannot remove legacy or in-flight files.
- Manual import/export and best-effort selection require a separate administrator rule. Static folder permissions apply only to Library resources.

## Dynamic Speech Milestone 1 status

Milestone 1 adds the neutral Runtime Speech API and an addon implementation without changing `TTSBridge` v1 or the existing WebUI synthesis route.

| Feature | Status | Evidence | Remaining limitation |
|---|---|---|---|
| Neutral Core API | Implemented and unit tested | `io.github.liquidcatmofu.abs.speech` records/enums, result invariant tests and `RuntimeTtsServiceRegistry` boundary | API has not yet been exercised by an external third-party addon |
| Async Runtime service | Implemented and component tested | `AddonRuntimeTtsService`, owned two-worker priority executor, bounded capacity and lifecycle registration | real Minecraft server lifecycle remains a runtime check |
| Cache policy | Implemented and unit tested | bridge tests cover `CACHE_ONLY`, `NO_CACHE` and existing reuse; Runtime service applies all five read/write combinations | no WebUI editor for policy |
| Deadline and diagnostics | Implemented and component tested | stage estimate diagnostics, deadline-risk fallback and continue-after-deadline tests | transfer/decode stages use defaults until playback feedback exists |
| Timing observations | Implemented and unit tested | world-scoped JSON, atomic writes, Provider/speaker/text buckets and EMA reload test | current Provider instrumentation measures its HTTP synthesis stage as one span |
| Priority and capacity | Implemented and component tested | emergency-before-background ordering and configured capacity rejection tests | no WebUI queue monitor yet |
| Cancellation | Implemented and component tested | queued removal, owned-thread interruption, idempotent service call and shutdown path | `HttpURLConnection` has no independent cancellation token; existing timeouts remain the final bound |
| Availability snapshot | Implemented and component tested | cached result, recent Provider snapshot, deadline risk and unknown-state behavior | deliberately does not probe Provider synchronously |
| Provider capabilities | Implemented as additive API | default `TTSProvider.capabilities()` preserves existing implementations | manual capabilities are added with Manual Provider |
| Runtime voice profiles | Partial | programmatic registry and `providerId/speakerId` compatibility mapping | file-backed named profiles and WebUI are deferred |
| Immutable speech registration | Implemented and unit tested | full SHA-256 IDs, idempotent atomic registration and duration extraction | runtime storage-capacity policy remains to be defined |
| Prepared playback integration | Partial | `PreparedSpeechSegment` contains registered lightweight asset IDs; store can resolve them internally | Speaker/Controller consumption of `abs-speech:` references is deferred to announcement integration |
| Manual Runtime verification | Verified working | user runtime log on 2026-08-04 confirms `availability`, VOICEVOX live synthesis, FFmpeg transcoding, immutable ABS registration and deadline success; user also confirmed request ID click-to-copy in Minecraft | cancellation remains difficult to exercise against one-second local synthesis; direct playback of the returned asset ID is not yet wired |
| Prepared Catalog resolution | Missing by milestone boundary | prepared full/phrase/segment enum values remain reserved | Milestone 2.5 exit decision and Milestone 3 |

The Runtime service currently resolves cached dynamic synthesis, new live synthesis, subtitle-only and unavailable. It does not claim prepared full utterance, phrase, segment or simplified transit-specific fallback. Simplified wording remains the announcement-side responsibility.

World additions are:

```text
abs_cache/speech/<full-sha256>.ogg
abs_speech/timing-observations.json
```

The nested immutable-asset directory is now traversed by Catalog-aware maintenance. Full-hash Ogg files referenced by the current Catalog snapshot are retained; unreferenced files older than the scan start are reclaimed without touching legacy root Ogg files or in-flight registrations.

## Dynamic Speech Milestone 2 status

This table describes the Milestone 2 baseline. For the current management API see [G/H authorization](dynamic-speech-gh.md). The browser controls were replaced by the scope-aware Milestone 2.5 I implementation described below.

Milestone 2 is complete. Core persistence, Catalog-aware GC, pronunciation invalidation and the operator review surface are implemented without changing the legacy Library/WebUI contracts.

| Feature | Status | Evidence | Remaining limitation |
|---|---|---|---|
| Canonical `SpeechAssetKey` | Implemented and unit tested | fixed named-field JSON, UTF-8, NFC, lowercase SHA-256 golden vector and normalization-equivalence tests | incompatible future encodings require a new key-format version |
| Catalog model | Implemented and unit tested | schema/key-format versions, orthogonal status/origin/manual workflow fields, duplicate-key and invariant rejection | OP status review only, without scoped delegation |
| Catalog snapshots | Implemented and unit tested | Catalog is embedded in world `abs_speech/management-state.json`, synchronized proposal construction, retained previous generation and `AtomicFiles` replacement | no recovery UI or audit export command |
| Catalog-aware asset GC | Implemented and unit tested | current Catalog content hashes protect nested immutable Ogg assets; recent/in-flight files are protected by the scan cutoff | capacity scheduling remains one startup scan |
| Pronunciation dictionary | Implemented and unit tested | atomic world snapshot, review status, JSON-safe Provider overrides and monotonic entry revisions | OP upsert only, without scoped delegation |
| Revision invalidation | Implemented and unit tested | the new dictionary revision and all matching older Catalog keys becoming `STALE` are committed in the same management snapshot | review history remains append-only audit data; the latest decision is now attached to each entry |
| Catalog/pronunciation API | Implemented and component tested | authenticated online-OP check, CSRF enforcement, bounded JSON parsing, Catalog status updates, pronunciation upsert and Ogg preview tests | real multiplayer authorization remains a runtime check |
| Catalog/pronunciation WebUI | Implemented and browser-verified (I) | Scope-aware `音声管理` panel consumes server-computed capabilities, filters Catalog and dictionary, separates edit/submit/review, shows conditional history and lazy preview, and handles 401/403/404/409 and scope-switch races. See [G/H/I authorization and verification](dynamic-speech-gh.md) | Interactive check uses the test-only loopback fixture; a running Minecraft client/Provider PCM session remains separate |

The former two-file Milestone 2 layout has been replaced pre-release by:

```text
abs_speech/management-state.json
abs_speech/management-state.previous.json
```

## Organization and authorization design status

Milestone 2.5 is a mandatory implementation gate before Inventory and preparation work. Its externally reviewed normative model is [organization-and-authorization.md](organization-and-authorization.md) and ADR-029, as amended for static audio by ADR-034. It adds Public and Organization Dynamic Speech scopes, separate static-audio ownership, a sealed authorization-scope hierarchy, actor-neutral short-lived handles, narrow automation grants, atomic audited management state, permanent organization tombstones and Personal/Organization/Public ownership selected for placed Speakers and Controllers.

The earlier exclusive static ownership types remain part of the management-state contract only. Library storage and decisions use the independent fields defined in ADR-034.

Milestone 2.5 is now **Partial**. Implemented and unit-tested foundations are immutable organization IDs and terminal tombstones; Public/Organization speech scope; legacy static-audio ownership types and enforced world-object ownership; Player/Automation/Integration/System/Anonymous actors; the sealed authorization-scope hierarchy; versioned role expansion; scoped Semantic ID factories; opaque non-serializable access handles; expiring ownership-transfer records; and one atomic management snapshot containing organizations, memberships, direct grants, transfers, Catalog, pronunciation and append-only audit events. State mutation and its audit event share one revision, the prior generation is retained, organization deletion is rejected and tombstoned IDs cannot be reused.

Runtime Speech now requires a server-issued handle for prepare, availability and cancellation. Handles bind the authenticated actor to a target scope, expire after 30 seconds by default and are rechecked against current organization status, membership, roles and direct grants. Anonymous Public callers receive only approved-resolution/view authority; dynamic cache use and live synthesis require `SPEECH_SYNTHESIZE`. The policy permits approved resolution for Archived organizations but denies synthesis and mutation. Prepared Catalog lookup is still missing. Ordinary Tombstoned or unknown organization handles are not issued. Active-request cancellation is limited to the submitting actor in the same scope, a scope preparation manager or OP. The OP runtime verification commands issue a fresh authenticated handle for each invocation.

The user manually verified the handle-backed command path in Minecraft on 2026-08-04: availability reported a ready cached method, prepare returned the expected immutable full-hash asset with `SYNTHESIS_CACHE_HIT`, and cancellation of the completed request was accepted as an idempotent no-op. Active in-flight cancellation and non-OP organization isolation remain unverified manually.

Speaker and Audio Controller BlockEntities now persist immutable `WorldObjectId`, Personal/Organization/Public owner and monotonic ownership revision in NBT. New ordinary player placement initializes the configured Personal or Public default; non-player placement is rejected, while command-created unowned objects fail closed for non-OP recovery. Server packet paths enforce configure and trigger permissions, Speaker shift-trigger is protected, the Architectury break event enforces break permission, and Controller target changes require link permission. Controller-to-Speaker execution rechecks that both objects retain the same owner or that the target is Public, so later ownership changes cannot silently create a cross-organization link. TOML contains a read-only ownership snapshot and is never an ownership restore source.

Organization and world ownership operations are now executable through server commands. OP can create/archive organizations, while OP or an Organization Manager can set and remove memberships. A player can select Personal, Public or an authorized Organization placement context for 30 minutes by default. Commands accept a 1–1440 minute duration and report the exact wall-clock expiration with offset. Public ownership is open to all Players by default; the world config can make placement and every Public world-object operation OP-only. The login default is independently configurable as Personal or Public. The selection remains active for repeated placement until changed or expired, and placement revalidates current membership/status rather than trusting client or item data. An invalid explicit selection cancels placement instead of silently assigning Personal ownership. Each successful Speaker or Controller placement reports the actual owner in the action bar.

Ownership transfer now supports an expiring request, target-side acceptance/rejection, source cancellation and reason-required OP override. Completion atomically records the `COMPLETED` management snapshot before applying the incremented BlockEntity ownership revision. Acceptance is safely retryable after an interruption, and the first server tick reconciles committed transfer chains when NBT application was missed. Completion resolves the loaded target from the request ID and verifies its identity and revision.

Speaker and Controller configuration screens now request a server-computed owner label and configure/trigger/link/transfer permission snapshot. Controller Play/Stop/Save and Speaker Save reflect that snapshot, both screens state when configuration is forbidden, and a save no longer closes the screen until the server explicitly acknowledges success. A denial remains visible in the screen and is also sent to the action bar. The embedded ownership screen can request a Personal/Organization/Public transfer, copy its request ID, and accept, reject or cancel it while the server rechecks distance, object ID, revision and current authority. For each visible active request the server supplies display-only source and target names, the wall-clock expiry, and action-specific capabilities. The screen identifies whose approval is pending; accept/reject are disabled for actors without target authority, and cancel is disabled without source authority. Ordinary owner labels no longer expose player UUIDs. Transfer operations disable their buttons while awaiting the server, retain the success or failure response, and rebuild the active request, owner label and button states from the server's post-operation access snapshot instead of leaving stale controls on screen.

Organization commands now include Manager-authorized `member list`, ROLE completion, ROLE summaries and exact expanded permissions. Permission failures are no longer hidden by Brigadier OP predicates: attempted create/archive/override operations reach the service and return a chat plus action-bar denial to a non-OP caller.

Manual multiplayer testing then exposed that the create/archive command adapter passed literal operator authority even after removing those Brigadier predicates. This was a command-layer bypass, not intended policy: both operations are OP-only and now pass the real command-source OP state to the fail-closed service. Organization archive is not deletion; IDs, records and audit history are retained and never reusable.

Transfer commands no longer require coordinates. Request acts on the Speaker or Controller the player is looking at within eight blocks. Accept and OP override need only the request ID: the server resolves its immutable object ID through a loaded-world-object index and revalidates the BlockEntity identity and revision. `transfer list` returns only active requests for which the actor is source, target or OP; request IDs support Tab completion and the list offers an Accept command suggestion. The block Transfer screen receives the visible active request for that object and pre-fills it. Expired pending requests are omitted and do not prevent a replacement request.

Organization archive is now a two-step destructive operation. The initial OP command creates no persisted mutation and returns a red confirmation action bound to the actor, organization, reason and a 60-second lifetime. Confirmation is single-use and rechecks current OP authority before invoking the audited archive transaction. Pending confirmations are process-local and cleared at server start/stop.

An initial Japanese in-game manual is now packaged as the data-driven `abs:guide` GuideME guide. `/abs guide` provides a clickable open action when GuideME is loaded, while `/abs help` remains available without it. The manual covers first playback, Speaker, Controller, WebUI, organizations and roles, ownership transfer, authorization modes and Dynamic Speech concepts. GuideME 20.1.5 is a development runtime and optional Forge metadata dependency only; Fabric and production installs without GuideME continue to load ABS normally. The integration contract is documented in `in-game-guide.md`.

Manual client verification found that GuideME 20.1.5's published command example and registered client command tree use different argument orders. ABS follows the runtime form `/guidemec abs:guide open`. The guide itself, Japanese rendering, item-tooltip `G` lookup and internal ownership/transfer links were confirmed working. Forge development can disable its GuideME runtime with `:forge:runClientNoGuideMe -Pguideme_dev_runtime=false`; this task uses a separate run directory so toggling the optional mod does not remove its registered guide item from an existing development world.

The same client acceptance showed an empty left navigation column. The start page lacked `navigation` frontmatter, so GuideME omitted it as a root node and rejected every `parent: index.md` child as orphaned. The start page now registers the `Audio Bounds System` root with the Speaker icon, and a resource regression test requires that root plus all eight child relationships.

Initial Fabric acceptance found two loader-specific UX issues. Architectury's placement event also runs during Fabric client prediction; the shared ownership guard treated the client `LocalPlayer` as an invalid non-server placer, cancelling only the predicted interaction before the server block appeared. The guard now runs only for a `ServerLevel`, preserving normal hand animation while retaining authoritative server validation. Fabric `/abs help` and `/abs guide` now state that GuideME has no Minecraft 1.20.1 Fabric build, link to GitHub, and identify Forge plus GuideME as the in-game-manual option.

Ownership-transfer UI now separates creation from processing. The upper section, `新しい所有権移転を依頼`, contains target kind, target identity and request creation. A divider separates the lower `未完了の移転リクエストを処理` section containing request ID, copy, optional rejection reason, accept, cancel and reject operations. Command placement lifetime is implemented as 30 wall-clock minutes by default with an explicit duration option. The `ABS管理端末` item opens a server-authored screen showing the current selection, lifetime, visible organizations, roles and whether each scope is selectable. Its selection lasts until changed or logout; Sneak-use cycles selectable scopes. Client packets and item state carry no authority, and placement still revalidates the selected organization. Organization membership editing is available from the J WebUI as well as commands.

Catalog and pronunciation administration derive ownership from scoped semantic IDs. Management updates apply deltas against the latest ManagementState v2 content. The [G/H permission table](dynamic-speech-gh.md) separates Editor access to dictionary fields from Reviewer access to review history. I adds the scope-aware management WebUI and read-only permission-info endpoint without a new frontend framework or client-side RBAC duplication. J adds the organization/member management WebUI through the existing organization service and archive confirmations. Public grant and block transfer WebUI, complete retirement checks and approved single-asset resolution and playback are still open.

## Dynamic Speech Milestone 2.5 I status — 2026-12-22

I implements the Dynamic Speech management WebUI in the existing HTML, CSS and plain JavaScript. `GET /api/speech/access` is a read-only endpoint backed by the existing authorization service; it returns only the actor's usable Public/Organization scopes (including empty active scopes with edit permission, excluding TOMBSTONED) and server-computed capability flags. Catalog entries expose `canPreview`, `canReview`, `canViewHistory` and, only when review is allowed, `generation`. Pronunciation entries expose `canEdit`, `canSubmit`, `canReview` and `canViewHistory`. Non-OP responses do not include Catalog or dictionary global revisions/updatedAt.

The `音声管理` button is no longer hidden by `me.isOp`. The panel supports scope selection, search, review-status filters, entry details, pronunciation and synthesis-profile revisions, reviewer-only approve/reject using the viewed generation, allowed-only history, lazy single-flight preview with abort/release on close/scope change, and separate pronunciation create/edit/submit/review actions. The edit form no longer exposes review-status selection. Clients send `expectedRevision` for edits/reviews and `expectedGeneration` for Catalog reviews, never auto-fill or re-send stale review data. Both 403 and 404 clear old permission/list state and re-fetch the actor's scopes and visible resources; loading/failure disables filters/actions and ignores filter events, while dialog drafts remain and save stays disabled until latest permission is confirmed. 401 invalidates internal state, dialog/list generations and all in-flight requests before showing the expired-session screen. Edit dialogs retain an independent generation and fixed target/revision so late responses cannot close another dialog or show another target's error. 409 conflict notification requires manual refresh.

Verification at 2026-12-22: Java 381 tests passed (common 334, authorization-api 3, authorization-core 7, tts-addon 37), Forge GameTest required 8 passed, and both Forge and Fabric main/addon builds succeeded. `node e2e/speech-admin-browser.mjs` passed 15 real headless-Chrome interaction steps against a test-only loopback fixture using the real `SpeechAdminApiHandler` and management services, covering the role matrix, organization isolation, Public/ARCHIVED limits, empty-scope creation, edit/submit/approve/reject, stale revision/generation, A→B→A replacement, 401/403/404/409, delayed/failed permission refresh, delayed save with another dialog, concurrent session expiry, preview rapid-click/abort/release, async scope switching, and static Library/TTS regression. Real Minecraft-client Web RPC integration (`integration` suite) passed on Forge and Fabric with the added speech-admin API and Ogg preview check. The browser fixture uses fixed responses for the unrelated Library/TTS endpoints; real Provider PCM playback remains a separate manual check.

## Dynamic Speech Milestone 2.5 J status — 2026-12-23

J adds the organization and member management WebUI in the existing HTML/CSS/plain-JavaScript frontend and a thin authenticated `OrganizationAdminApiHandler` under `/api/organizations`. It delegates every mutation to `OrganizationManagementService`/the existing core organization service and management state; no REST-specific authorization policy or storage format exists. The handler lists only organizations visible through membership, active grants or OP, returns server-computed flags (`canCreate`, `canManageMembers`, `canSetMembers`, `canRemoveMembers`, `canArchive`), omits global management-state revisions, filters member lists through `MEMBERSHIP_MANAGE` evaluated together with the returned list from one immutable ManagementState snapshot, and returns 404/403/409 through the same authenticated/CSRF Web RPC route. Member mutations require online player UUIDs matching existing commands and require `expectedRoles` (omission, non-array, null, non-string or unknown roles return 400). `expectedRoles` is checked against the latest role set inside the organization transaction for both set and remove, including a member already removed by another operation (409), and rejected operations add no state/audit/revision. Removal through the J Web API also revalidates the latest organization lifecycle inside the transaction and rejects archived organizations; the existing command path keeps its prior OP recovery behavior. Authoring roles are never inferred from request bodies. OP creation validates `OrganizationId`, distinguishes ID from display name, audits creation, does not add the creator as manager and rejects active/archived/tombstoned ID reuse. Archive request/confirm uses the shared process-local `OrganizationArchiveConfirmations` (mandatory reason, 60-second expiry, actor/organization/reason binding, single use, cleared on server restart, current identity/OP recheck) and no tombstone operation was added.

The WebUI adds `組織管理` with organization list/detail, role-permission table, OP-only creation, explicit full-role-set checkboxes for add/edit/remove (pre-checked from the server snapshot and sending `expectedRoles`), and two-step OP archive controls. It reuses the I handling for 401 invalidation, 403/404 visible-range refresh, 409 conflict notice, generation-guarded async responses, draft retention on conflict/failure and stale-permission re-display prevention. The member form and org list are cleared/hidden on permission loss, and a stale row save preserves the user's checkbox draft while showing the conflict.

Verification at 2026-12-23: Java 389 tests passed (common 341, authorization-api 3, authorization-core 8, tts-addon 37), 0 failed/errors/skipped; Forge GameTest 8/8 passed; Forge and Fabric main/addon builds succeeded. `node e2e/speech-admin-browser.mjs` passed 19 real headless-Chrome steps (the existing 15 plus J viewer visibility, OP create/multi-role/archive two-step/expiry/actor-binding/OP-loss, manager stale role-set conflict with draft retention, member removal revoking Dynamic Speech scope, permission revocation and organization 401 handling). Real Minecraft Web RPC integration passed on Forge (`mxzr9kpg`, 111.6 s) and Fabric (`mxzrc1ye`, 111.5 s) with the added `organization-member-admin-over-web-rpc` group covering non-OP denial, command→WebUI reflection, WebUI member roles→command reflection, stale `expectedRoles` 409, member removal, two-step archive request/confirm with no mutation on request, replay denial and archived mutation rejection. The WebUI uses POST for member updates because the existing Web RPC metadata allowlist accepts GET/POST/PATCH/DELETE, not PUT; the handler also accepts PUT/POST/PATCH for direct API use. Follow-up hardening on PR #8 made `expectedRoles` mandatory on all J member mutations, rejected removals of already-removed members with 409, revalidated archived lifecycle inside the removal transaction for the Web API while preserving existing command OP behavior, and unified member-list authorization with list generation on one ManagementState snapshot; verification at 2026-12-23 recorded 395 Java tests passed (common 344, authorization-api 3, authorization-core 11, tts-addon 37), Forge GameTest 8/8, browser 19/19, and real Web RPC integration Forge (`mxzsemxb`) / Fabric (`mxzsh1zk`). Remaining Milestone 2.5 WebUI work is K (Public grants), L (block transfer), complete lifecycle retirement checks and approved single-asset resolution/playback.

## Audio playback synchronization

Playback synchronization uses the audio selected at start, including Controller playback. A compatible client entering a dimension can receive active speaker sessions, and obsolete downloads are invalidated on transition. [Verification and remaining coverage](e2e-phase5ef-verification.md)

The manual PCM suites cover calibrated spatial attenuation, listener rotation, independent mixed sources, playback controls, and cached playback after reconnect or dimension changes. They run with isolated Wave Writer settings on the recording client. [Phase 6 verification and outstanding observations](e2e-phase6-verification.md)

## Build and modules

- Target: Minecraft 1.20.1, Architectury 9.2.14, Forge 47.4.10, Fabric Loader 0.19.3.
- Source and target compatibility: Java 17.
- Initial audit host JDK: Temurin 25.0.3. The release-gate build now also passes on Microsoft OpenJDK 17.0.19.
- Modules: `authorization-api`, `authorization-core`, `common`, `fabric`, `forge`, `tts-addon`, `tts-addon-fabric`, `tts-addon-forge`.
- `./gradlew build` succeeded on 2026-07-13 for the six modules present then.
- Ordinary unit tests run in both authorization modules, `common` and `tts-addon`; GitHub Actions runs the full build and Forge GameTest on Java 17.
- `release-checklist.md` separates automated gates from the remaining single-player, two-client and Provider acceptance checks.

## Feature inventory

Phase 5 and 6 evidence below refers to the linked verification records above. Remaining checks describe coverage limits, not a separate test infrastructure roadmap.

| Feature | Status | Evidence | Main classes | Risks | Next action |
|---|---|---|---|---|---|
| Web dashboard and authentication | Implemented, partially tested | HTTP tests verify loopback-only binding, unauthenticated 401, rotating auth URLs, HttpOnly/SameSite cookies and authenticated WebUI delivery; session expiry/invalidation is also covered | `ClientWebServer`, `WebRpcClient`, `WebRpcService`, `WebApiRouter`, `WebSessionStore` | Phase 5 verified RPC authentication, CSRF and reconnect via HTTP helpers | Check interactive browser workflows separately |
| WebUI library configuration | Implemented, partially tested | Pure tests cover bounded chunk assembly plus RPC method/path/body/digest metadata validation; relative path segments are rejected before routing; large bodies use temporary files | `LibraryApiHandler`, `WebRpcService`, `WebRpcRequestBody`, `WebRpcProtocol`, `webui/app.js` | MCTest exercises authenticated Web RPC, permission changes and transfer approvals. Interrupted upload coverage is incomplete | Check interruption when changing upload handling |
| TTS provider discovery | Implemented, partially tested | Five providers are registered; fake-provider bridge, parameter validation and five-second discovery-cache tests pass | `TTSAddon`, `TTSProviderRegistry`, `AddonTTSBridge` | A cache miss still probes synchronously; registry has no lifecycle reset | Add an asynchronous refresh path if runtime latency remains visible |
| VOICEVOX-compatible synthesis | Verified working | Manual synthesis was confirmed during development; bounded-reader and loopback HTTP fixture tests cover response sizes, HTTP errors and malformed JSON | `VoiceVoxCompatibleProvider`, `TTSSynthesisException` | Blocking calls occupy a Web RPC worker; Phase 5 covered fixture timeout, 503 and recovery, not every real engine | Verify timeout and unavailable-engine messages at runtime |
| WAV/audio-to-Ogg transcoding | Verified working | User confirmed operation after Core/TTS consolidation; tests cover bit-exact command flags plus process success, timeout escalation and interruption cleanup | `FfmpegTranscoder`, `ExternalProcessRunner` | 90-second timeout is fixed; a real failed FFmpeg invocation remains manual | Verify a configured non-default FFmpeg path |
| TTS library registration | Implemented, partially tested | Original path was runtime-verified; same-request lookup now occurs before Provider synthesis and again under the synchronized registration path | `LibraryTts`, `TtsEntry`, `AtomicFiles`, `AudioContent` | Group commit is metadata-last rather than a filesystem transaction; existing duplicate development entries are not removed automatically | Integration checks duplicate registration and re-synthesis during playback. Keep provider-specific checks separate |
| Audio upload and library storage | Implemented, partially tested | Upload is bounded; Ogg/source/metadata use metadata-last atomic commits; malformed folder/audio/TTS/sequence JSON is isolated and unsafe folder IDs are rejected | `LibraryAudio`, `LibraryTts`, `LibrarySequence`, `ABSLibrary`, `FfmpegTranscoder`, `AtomicFiles` | No static eviction policy. MCTest verifies upload and playback, then transfer and restart in persistence | Define safe retention and capacity policies |
| Core/Add-on boundary | Implemented and contract-tested | TTS addon implements the Core-owned v1 bridge; public types and additive compatibility policy are documented and the synchronous signature has a reflection test | `TTSBridge`, `TTSBridgeRegistry`, `AddonTTSBridge`, `tts-bridge-api-v1.md` | Synchronous byte-array API still hides cancellation | Add a compatible optional interface only when a concrete async consumer exists |
| One-time audio delivery | Implemented, partially tested | Per-player tokens reject cross-player consume/discard; busy/stopped services reject before consuming the token; clients retry typed transient errors up to three attempts with bounded backoff | `TokenStore`, `AudioTransferRetryPolicy`, `PlayAudioPacket`, `AudioTransferService` | Phase 5 verified live delivery, not forced busy retry | Check contention separately |
| Client download and playback | Implemented, partially tested | Bounded ordered-chunk assembly and the 128 MiB disk cache have unit coverage | `SpeakerAudioManager`, `ChunkedTransferAssembler`, `ClientAudioCache`, `ABSDynamicSoundStore` | Phase 5 verified transfer and cache reuse. Hashless data cannot verify identity | Preserve Phase 6 mix and sync behavior |
| Fixed speaker bounds audio | Implemented, partially tested | Pure tests cover all four bound shapes, curve monotonicity and hard silence at/outside the configured boundary; tickable sound reads those calculations | `ABSSpeakerSoundInstance`, `AudioBounds`, `FalloffCurve` | Phase 6 measured selected positions and curves. No independent outer width | Preserve boundary silence pending a falloff decision |
| Moving 3D source | Missing | No entity-following sound implementation | — | Original specification is not fulfilled | Keep out of the stabilization milestones |
| 2D/UI playback | Missing | No separate 2D playback API or sound instance | — | Original specification is not fulfilled | Keep out of the stabilization milestones |
| Playback sequence | Implemented, partially tested | Tests cover metadata CRUD, queue decisions and Ogg duration parsing; a headless GameTest verifies Controller-to-Speaker start, temporary ref restoration and timed completion with a controlled audio fixture | `LibrarySequence`, `AudioControllerBlockEntity`, `ControllerSignalTransition`, `ControllerQueuePlan`, `ControllerQueueTiming` | Phase 5 exercised Controller playback and Phase 6 measured playback controls | Keep queue order and stop behavior stable |
| Subtitle HUD | Partial | Pure tests cover packet metadata, text normalization, audio-length duration, final fade, source-specific clearing and replacement of the single title/subtitle overlay | `PlayAudioPacket`, `SubtitleOverlayManager`, `SubtitleHudRenderer` | Not a multi-cue timed `SubtitleTrack`; Phase 5 checked subtitle state, not pixel output | Define a compatible timed-track extension only if needed |
| Speaker/controller TOML | Implemented as snapshot | BlockEntity NBT is the authoritative restore source; configuration saves also produce comment-preserving operator-readable TOML | `SpeakerTomlConfig`, `AudioControllerTomlConfig`, ADR-018 | Manual TOML edits are not imported automatically | Add an explicit authorized import command only if operators need it |
| TTS configuration | Implemented but untested | `config/abs-tts.toml` is generated and loads validated cache capacity, FFmpeg path and five engine base URLs at startup | `TTSConfig`, `TTSAddon` | No live reload or WebUI editing; URL changes require restart | Verify a non-default local/remote engine URL at runtime |
| TTS cache | Implemented, partially tested | The addon checks a deterministic, format-versioned full-request cache before Provider synthesis; validated atomic entries use a 128 MiB access-time LRU and same-key requests are serialized | `AddonTTSBridge`, `TTSAudioCache`, `DiskCachePruner` | Format version must be incremented when synthesis output encoding changes | Verify eviction and cache hits with a real Provider |
| Server lifecycle | Implemented, partially tested | Audio transfer, Web RPC and library-maintenance services have idempotent start/stop/restart tests; FFmpeg conversion and probes share tested termination handling; owned executors stop with the server | `ABSServerLifecycle`, `AudioTransferService`, `WebRpcService`, `FfmpegSupport`, `LibraryCacheMaintenance` | World persistence across restart was exercised separately from full service cleanup; provider bridge has no shutdown hook | Check service cleanup on restart |
| Client lifecycle | Implemented, partially tested | Loopback WebUI server start/stop/restart is tested; active sound/subtitle state and in-flight downloads clear on player quit | `AudioBoundsSystemClient`, `ClientWebServer`, `SpeakerAudioManager` | Download executor lives for the client process, although its threads are daemon threads | Add disconnect-during-download integration test |
| Authorization | Implemented, partially tested | Pure tests cover session lifetime, mutation headers, the B1 class matrix, B2 metadata and legacy rejection; block mutation checks exist; J adds authenticated organization/member WebUI tests covering visibility, OP-only create/archive, member lifecycle, role conflicts, revocation and persistence | `WebSessionStore`, `WebAuthHelper`, `OrganizationAdminApiHandler`, `ABSLibrary`, `ABSNetwork` | Unowned objects deny ordinary configuration. Real-client authorization checks do not cover every direct payload | Close the resource gaps above |
| Error handling | Partial | Failures are caught at HTTP/provider boundaries; Provider JSON/WAV/error bodies are bounded | Multiple | Most errors collapse to HTTP 502 or null; diagnostic playback logs use WARN | Add typed failures and rate-limited/user-facing diagnostics |
| Automated tests | Partial | Java tests, Forge GameTest and both-loader real-client suites have passed at the linked checkpoints | Test sources under `common`, `tts-addon` and `forge/src/gametest` | Real-client coverage is scenario-specific | Add only feature-specific regressions |
| CI | Verified at the pre-merge checkpoint | GitHub Actions runs the complete Gradle build and Forge GameTest on Temurin Java 17 with read-only repository permissions | `.github/workflows/build.yml` | Manual E2E suites are separate | Record results for each release candidate |

## Storage locations

- World ownership policy: `<world>/serverconfig/abs-authorization.toml`
- TTS addon global config: `<game>/config/abs-tts.toml`
- World library metadata: `<world>/abs_library/<folder-id>/...`
- Core audio cache: `<world>/abs_cache/`
- Command-side TTS cache: `<world>/abs_cache/tts/`
- Speaker TOML: `<world>/abs/speakers/<dimension>/...`
- Controller TOML: `<world>/abs/controllers/<dimension>/...`, with a legacy lookup under `serverconfig/abs/...`
- Block configuration also persists in block-entity NBT.

## Threads and executors

| Owner | Work | Current lifecycle |
|---|---|---|
| `AudioTransferService` scheduled pool (2 daemon threads) | Bounded server audio reads and paced Minecraft chunk sends | Owned and stopped on server stop; at most two active transfers globally and per player |
| `SpeakerAudioManager` fixed pool (2 daemon threads) | Client cache reads, transfer waits and integrity checks | Tasks are tracked and interrupted on stop/disconnect; requests have timeouts |
| `WebRpcService` worker pool (4 daemon threads) | Potentially blocking API dispatch, including Provider and FFmpeg calls | Owned and interrupted on server stop; at most four assembling requests per player |
| `WebRpcService` scheduler (1 daemon thread) | Response chunk pacing and stale-request cleanup | Isolated from blocking API work; owned and stopped on server stop |
| `ClientWebServer` fixed pool (4 daemon threads) | Loopback static files and browser request waits | Starts on `/abs ui`; owned and stopped on client disconnect |
| `WebRpcClient` single scheduled daemon thread | Request chunk pacing and timeout completion | Process-owned daemon; pending requests clear on client disconnect |
| `FfmpegSupport` single daemon thread | Startup capability probe | Owned and stopped on server stop; external probes are time-bounded |
| `LibraryCacheMaintenance` single daemon thread | Catalog-aware speech cleanup, static sweep disabled | Runs once after HTTP startup; owned and stopped before HTTP shutdown |
| Minecraft server thread | Network packet callbacks queued through Architectury | Controller/speaker mutation occurs here |
| External ffmpeg process | WAV-to-Ogg conversion | 90-second timeout with graceful then forced termination |

## TODO/FIXME and hidden stubs

No literal `TODO`, `FIXME`, `UnsupportedOperationException`, or `NotImplemented` markers were found. TOML load helpers remain available for a possible future explicit import command, but BlockEntity NBT is intentionally the only automatic restore source.

## 2026-12-23 — Standard editing mode and optional Permissions addon

| Item | Status | Evidence / notes |
|---|---|---|
| `[editing] allow_edit_others` | Implemented | `WorldOwnershipConfig` server-authoritative load/default true/persistence; config tests |
| Standard policy for Library/World objects/Dynamic Speech | Implemented and unit-tested | `DefaultSpeechAuthorizationService`, `StandardLibraryPolicy`, `StandardEditingAuthorizationTest`, `StandardDynamicSpeechTest`, GameTests; provider failure tests |
| Dynamic Speech solo registration immediate usability | Implemented and unit-tested | New Catalog `AVAILABLE` / pronunciation `APPROVED`; existing unapproved/rejected/STALE not auto-approved |
| Optional `permissions-addon` | Implemented, built for Forge/Fabric | Detailed engine/management/review/tests moved; `PermissionsProvider`; no API class duplicate; no NightConfig in addon artifacts |
| Data preservation | Implemented | Same `ManagementState` schema/files; org/membership/grant/ACL/owner/review history retained; unknown JSON fields preserved; no state conversion |
| UI capability contract | Implemented | `GET /api/me` capability flags; standard UI hides org/ACL/review controls; feature errors HTTP 501/503; basic UI retained |
| Provider failure handling | Implemented and unit-tested | Failing/guarded services and Library policy; never falls back to standard allow |
| Real dedicated-server/client matrix | Unverified | Builds and unit/GameTest only in this session; e2e scripts/fixture moved and artifact lists extended |

See [authorization-addon.md](authorization-addon.md), [authorization-modules.md](authorization-modules.md), and [authorization-addon-verification.md](authorization-addon-verification.md).
