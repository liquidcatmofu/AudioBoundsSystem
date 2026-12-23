# Dynamic Speech and Manual Provider Implementation Plan

## Scope and compatibility baseline

This plan implements Dynamic Speech Preparation and Manual Provider incrementally on top of the stable ABS Core and TTS addon path. The original comparison used `90ddd5d` and `d682b05`. The [post-Phase 6 audit and proposed review units](post-phase6-audit.md) use main `e303c3f`. A/B1/B2 were approved. The C/D1 baseline and D2 restrictions are approved. Recursive deletion remains disabled. The [D3 baseline](static-library-d3-design.md) is approved. E, F and static M are implemented on normal servers. See [acceptance evidence](static-library-acceptance.md).

The following contracts remain in scope for preservation.

- loopback WebUI and Minecraft Web RPC;
- synchronous `TTSBridge` v1 discovery and synthesis;
- VOICEVOX-compatible Provider synthesis;
- Core FFmpeg process execution;
- `LibraryTts` registration conventions, audio formats and the `lib:` reference structure;
- server/client audio transfer and content-hash caches.

Forge 1.20.1 and Java 17 remain the release gate. Transit-specific classes, A.I.VOICE2 automation and proprietary project formats remain out of scope.

## Milestone 0 — Service-boundary audit and design

Status: Complete (2026-08-04).

Deliverables:

- `architecture-decisions.md`: accepted contracts, key format, atomicity, rollback, deadline, coverage and ZIP-safety decisions;
- this implementation plan;
- `implementation-status.md`: evidence-based inventory and contract-gap table;
- `testing.md`: canonical Milestone test record;
- no broad feature implementation.

Exit criteria:

- current WebUI synthesis, Provider, FFmpeg, registration, cache and playback paths are identified from code;
- differences between current APIs and the accepted Dynamic Speech contracts are explicit;
- destructive compatibility changes are classified;
- canonical persistence identity and import commit model are fixed;
- regression `test`, `build` and the applicable Forge GameTest baseline are recorded.

## Milestone 1 — Neutral Runtime Speech API

Status: Complete (2026-08-04). Automated evidence is recorded in `testing.md`; real Provider and external-addon runtime checks remain listed as manual limitations rather than implementation blockers.

1. Add neutral contracts to ABS Core under a provider-agnostic speech package:
   `RuntimeTtsService`, registry/service lookup, `SpeechRequest`, `SpeechRequestId`,
   `SpokenContent`, `SpeechDiagnostic`, `SpeechResolutionResult`,
   `SpeechAvailability`, `CachePolicy`, `ResolutionPolicy`, `PreparedSpeech`,
   lightweight prepared segments, subtitles and provenance.
2. Use `Optional<PreparedSpeech>` in `SpeechResolutionResult` and validate method/result invariants.
3. Keep `TTSBridge` v1 unchanged. Implement the service in the TTS addon with an adapter to existing `AddonTTSBridge`, Provider and synthesis cache.
4. Add an owned bounded executor, queue ordering, idempotent cancellation and lifecycle shutdown. No Provider, FFmpeg, hashing or registration work runs on the main thread.
5. Add stage timing observations, conservative defaults, safety margin and `UNKNOWN` handling.
6. Implement availability and initial resolution methods: cached synthesis, live synthesis, subtitle-only and unavailable. Prepared Catalog methods may report unavailable until Milestone 2.

Exit: another addon can compile against Core only and asynchronously resolve speech through the installed TTS addon without breaking the existing WebUI.

## Milestone 2 — Canonical keys, Catalog and pronunciation

Status: Complete (2026-08-04). Core persistence is in `0b5cf83`; the operator review API and WebUI are in `566ceaf`.

1. Implement one canonical-key utility with NFC, fixed named-field JSON, UTF-8 and SHA-256. Add golden vectors and normalization-collision tests.
2. Add `SpeechAssetKey`, `SpeechCatalogEntry`, orthogonal asset status/origin and Catalog schema versions.
3. Add a world-scoped, immutable, full-content-hash Core audio-asset store. Registration is idempotent and never deletes a referenced predecessor first.
4. Persist Catalog snapshots by atomic replacement and extend orphan GC to consider Catalog references.
5. Add `PronunciationEntry`, dictionary persistence, `ReviewStatus`, revision invalidation and `STALE` transitions.
6. Add the smallest WebUI surfaces for Catalog and pronunciation review using the existing router, authentication, CSRF and RPC transport.

Exit: prepared assets are addressable independently of display paths and revision changes safely become stale.

## Milestone 2.5 — Organizations, authorization and world ownership

Status: Partial. Organization services, handles, management transactions, commands, placement, transfer and world-object controls are implemented. The new static evaluator and folder store exist alongside scoped speech ID factories. Static Library enforcement is active. See [G/H and the proposed N connection](dynamic-speech-gh.md) for Dynamic Speech. I adds the Dynamic Speech management WebUI and J adds the organization/member management WebUI over the existing services; Public grant (K), block transfer WebUI (L), complete retirement checks and approved single-asset playback remain open. See the [decision list and dependencies](post-phase6-audit.md) before implementing the remaining requirements of [the authorization design](organization-and-authorization.md) and ADRs 029–031 and 034.

The following are target requirements. ADR-034 and S3/S9 retire only legacy static Library authorization data. No conversion is permitted. D3 upgrades management v1 to v2 after backup. Block NBT, other RBAC and network formats are unchanged.

1. Preserve Public and Organization Dynamic Speech scopes, immutable organization IDs, tombstones, membership, multi-role permission expansion and OP override. Apply the separate static resource model below.
2. Add Player, Automation, Integration, System and Anonymous actors, the sealed authorization-scope hierarchy and non-persistable server-issued access handles.
3. Persist organizations, grants, scope-aware Catalog/pronunciation, ownership transfers and logically append-only audit events in one atomic `management-state.json`, retaining the previous generation. No pre-release schema migration is required.
4. Centralize scoped Semantic IDs while preserving the accepted `SpeechAssetKey` field order and canonical byte format.
5. Derive Catalog and pronunciation scope from ScopedSemanticId alone. Validate any supplied scope and record trusted review provenance.
6. Revise Runtime Speech prepare, availability and cancel operations to accept access handles and enforce request ownership.
7. Replace Speaker and Audio Controller owner UUIDs with immutable object IDs, ownership revisions and Personal, Organization or Public ownership.
8. Add server-validated placement-scope selection, expiring two-sided ownership transfer and consistent configure/trigger/link/break checks.
9. Add organization, membership, Public grant and ownership management surfaces to the authenticated WebUI. (I Dynamic Speech and J organization/member surfaces are implemented; K Public grant and L block-transfer WebUI remain.)
10. Verify cross-organization isolation, company-specific pronunciation, Public read-only compatibility, Archived/Tombstoned rules, non-persisted handle issuance, audit atomicity, narrow automation grants, transfer acceptance, OP recovery and world-object ownership through unit/component/GameTest/manual multiplayer checks.

Exit: two organizations can safely maintain different readings for identical display text, place and operate separately owned world objects, and resolve and play one approved asset by exact key. Anonymous Public access requires no mutation or synthesis authority. Existing text-only requests cannot identify an exact Catalog key.

### Static Library delivery order (ADR-034)

The [static resource contract](static-audio-authorization.md) fixes independent Owner and optional Organization, first-match class selection and six permission bits. The former exclusive static owner model is retired. S1–S10 are approved. The E/F baseline is approved. Playback I/O and static M are approved. Only empty leaf folders can be detached atomically. The [review plan](post-phase6-audit.md) tracks these dependencies.

1. A → B1. Agree on compatibility cases, then isolate the ABS decision function using existing identity and organization snapshots. Exercise the permission matrix without changing RBAC.
2. B2 → C. Establish version detection, non-destructive rejection of old metadata and round-trip persistence before routing lists, previews and reference checks through READ.
3. D1 and D2. Separate WRITE registration/editing from CONFIGURE sharing, permission changes and deletion. D3 covers bilateral transfer and organization association independently of block transfers.
4. E → F. Check static READ alongside existing block checks at save and execution. Verify revocation, sequence steps and dimension resync.
5. M. Restrict Archived organization access and block retirement on linked, pending or uncertain resources. Keep the global veto until speech and unloaded world objects can be checked. No silent conversion or additional background services.

Static exit criteria include first-match denial even when Others has broader access, no role-based escalation, no legacy fallback or overwrite, validated transfer and deletion boundaries, and correct replay after permission changes. Existing speech and world-object acceptance conditions remain in force.

Post-Milestone 2.5 compatibility work may add the proposed optional LuckPerms permission provider and restart-bound `TRUSTED_SERVER`, `OWNER_OR_OP` and `DISABLED` modes documented in [organization-and-authorization.md](organization-and-authorization.md). `DISABLED` bypasses routine ABS scope authorization, but none of these modes weaken archive confirmation, OP recovery auditing, object identity or ownership persistence invariants.

The cross-cutting in-game documentation checkpoint ships a data-driven GuideME guide and `/abs guide`, with `/abs help` as the loader-independent fallback. GuideME remains an optional Forge-only integration for Minecraft 1.20.1 and must not become a Core or Fabric runtime requirement. See [in-game-guide.md](in-game-guide.md).

## Milestone 3 — Inventory, preparation and coverage foundation

1. Define `SpeechRequirement` as the compiler input. Do not introduce `AnnouncementPlan` or transit domain classes into Core or the TTS addon.
2. Add deterministic inventory compilation, canonical deduplication, cardinality classification and segmentation limits.
3. Add bounded preparation jobs with ID, state, progress, cancellation, queue limits and the specified priority order.
4. Add strict, effective and file-count coverage with category, weight and importance semantics.
5. Extend the single-asset resolution from Milestone 2.5 to phrase and segment sequences ahead of cached/live synthesis.

Exit: a finite neutral requirement set can be audited, prepared and resolved with deterministic coverage.

## Milestone 4 — Generic Manual Provider

1. Add capability-based providers and generic manual profiles without weakening existing Provider behavior.
2. Export deterministic Production Packs containing schema-versioned manifest, recording sheet, pronunciation, context, README and scripts.
3. Implement the complete archive-safety rules from ADR-026 with bounded background I/O.
4. Validate imported audio, use the existing Core FFmpeg execution seam, and register immutable assets.
5. Implement `ATOMIC_PACK` as default and explicit administrator-only `BEST_EFFORT_ITEMS`.
6. Commit one Catalog snapshot per successful import operation and retain item-level reports. A failed Catalog commit may leave only unreferenced immutable assets for GC.

Exit: a Generic Pack round trip reaches Catalog approval without a live synthesis Provider.

## Milestone 5 — A.I.VOICE2 manual preset

1. Add neutral UTF-8 text, CSV, JSON manifest and WAV conventions only.
2. Generate `README-AIVOICE2.md`, numbered `sequence_assetId` scripts and pronunciation/tuning guidance.
3. Exercise Asset ID, expected filename, sequence and sidecar matching.
4. Perform and record the manual export/render/import/listen/approve flow.

Exit: the preset supports documented manual production without automating A.I.VOICE2 or generating undocumented formats.

## Milestone 6 — Announcement-facing integration

1. Use a fake transit-side adapter to compile fake plans into neutral `SpeechRequirement` values.
2. Test prepared, cached live, new live, manual-only, simplified, subtitle-only and unavailable paths.
3. Verify alternative Plan coverage and deadline-risk behavior.
4. Resolve prepared segments into existing ABS playback requests without adding transit types to the TTS addon.
5. Run all unit/component/integration tests, Forge build and Forge GameTest, then execute remaining manual acceptance checks.

Exit: the end-to-end fake announcement flow satisfies the accepted checklist while the stable WebUI path remains operational.

## Original Milestone 0 contract gaps and compatibility strategy

Historical comparison only. Runtime Speech, canonical keys, immutable registration, Catalog, pronunciation and deadline estimation have since landed within the limits recorded in [implementation status](implementation-status.md).

| Area | Milestone 0 contract | Accepted target | Strategy |
|---|---|---|---|
| Runtime result | synchronous `byte[]` through `TTSBridge` | async `SpeechResolutionResult` | additive Core API and addon adapter; retain v1 |
| Absence | `null` bridge, exceptions, optional lookups | explicit availability and optional prepared speech | use `Optional`, diagnostics and validated results |
| Provider model | live synthesis methods only | enumerated live/manual capabilities | additive capability adapter |
| Identity | request-specific length framing; library UUID plus hash suffix | NFC canonical named fields and full SHA-256 | centralized v1 canonicalizer; display paths excluded |
| Registration | per-entry mutable library metadata | immutable asset registration plus Catalog snapshot | new Core seam; legacy library unchanged |
| Compilation input | no inventory compiler | neutral `SpeechRequirement` | transit expansion remains outside TTS addon |
| Status | no Catalog/manual workflow | separate asset, manual-production, origin and review state | new orthogonal fields |
| Deadline | fixed HTTP/FFmpeg timeouts only | stage estimate plus policy and diagnostics | measured/default estimates; strict `UNKNOWN` rule |
| Coverage | none | strict/effective weighted Plans plus file count | new deterministic calculator |
| Bulk import | single audio upload only | atomic pack or explicit best effort | staged validation and one Catalog commit |

`TTSBridge` v1 and the `lib:` reference structure remain compatible. ADR-034 retires the legacy Library sharing route and metadata. The pre-release Runtime Speech API already requires an access handle. Preserve that contract. A future internal path/stream synthesis seam can remain additive. Changing or removing `TTSBridge` v1 or silently migrating legacy Library metadata still requires a separate compatibility decision.

## Verification and records

At every Milestone, run the relevant unit/component/integration tests followed by the project `test` and `build` tasks. Run Forge GameTest whenever Core playback, registration, lifecycle or networking can be affected. Record the environment, exact commands, failures, skips, manual checks, limitations and CI evidence in `testing.md`; detailed logs may live under `docs/test-results/` only when linked from that canonical record.

## Authorization addon separation and standard editing mode (2026-12-23)

Status: Implemented in the working tree, build-tested (405 Java tests, 8/8 Forge GameTests; details in [authorization-addon-verification.md](authorization-addon-verification.md)).

- ABS common now runs a standard editing policy (`DefaultSpeechAuthorizationService`) with `serverconfig/abs-authorization.toml` `[editing] allow_edit_others = true|false` (default true). Authenticated players keep view/use/playback; collaboration is configurable; owner/registrant is recorded from trusted server context/audit history; existing states/data are preserved.
- `permissions-addon` (`abs_permissions`) optionally supplies the detailed policy, organization/member/grant/transfer management, static Library ACL policy and Catalog/pronunciation review workflow, using the existing unified `ManagementState` snapshot and `authorization-core`.
- `SpeechAuthorizationServiceRegistry` is the single provider connection; failures fail closed with diagnostics/feature errors. No schema, NBT, semantic ID or store split migration was performed.
- Existing detailed tests moved to `permissions-addon`; standard-mode tests were added to `common`. Existing docs were updated; old milestone records are retained.
