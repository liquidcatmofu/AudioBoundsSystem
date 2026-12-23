# Testing Record and Strategy

## Authorization addon separation verification — 2026-12-23

| Field | Result |
|---|---|
| Scope | Standard ABS editing policy and optional `permissions-addon` (`abs_permissions`) extraction, review workflow move, data preservation/diagnostics |
| Environment | Windows 11 amd64; Temurin 17.0.21.1 (Gradle 8.8); Node.js 24.11.1; default JAVA_HOME Java 8 cannot configure the project |
| Commands | `./gradlew :authorization-api:compileJava :authorization-api:test :authorization-api:verifyIsolation :authorization-core:compileJava :authorization-core:test :authorization-core:verifyIsolation`; `./gradlew clean test build`; `./gradlew test build`; `./gradlew :forge:runGameTestServer`; `node --test e2e/tests/*.test.mjs`; `node e2e/speech-admin-browser.mjs`; `node e2e/verify.mjs e2eTest --loader forge|fabric --suite integration --order ab`; `node e2e/verify.mjs e2eTest --loader forge|fabric --suite all --order ab`; `node e2e/verify.mjs smokeTest --loader forge|fabric`; `git diff --check` |
| Java tests | 413 passed, 0 failed/errors/skipped (authorization-api 3, authorization-core 11, common 204, permissions-addon 158, tts-addon 37). Detailed organization/role/grant/ACL/transfer/review tests were moved to `permissions-addon`; standard policy, config, Dynamic Speech, HTTP Catalog visibility/preview, OP editing, registration-only ownership, non-player grant disabling and schema-aware unknown-field preservation tests were added to `common`. Detailed-mode regression coverage verifies `AVAILABLE` Catalog entries remain approved-only for general readers when the Permissions addon is active. |
| Forge GameTest | All 8 required tests passed. Two previously detailed-Library ACL GameTests were adapted to standard-mode behavior; detailed ACL regressions remain in the addon JUnit suite. |
| Builds | All main/addon Forge and Fabric modules and `tts-addon` built successfully. Common JAR contains `authorization-api` only (no `authorization-core`, no addon classes); addon Forge/Fabric JARs contain `authorization-core` and no duplicate API classes or NightConfig bundle. |
| Browser/E2E | Browser fixture moved to `:permissions-addon:speechBrowserFixture`; 19/19 headless-Chrome steps passed with 0 page exceptions. Runner tests 61/61 passed. Real-client integration passed on Forge (`my01ig6k`, 6/6 groups) and Fabric (`my01lh33`, 6/6); Clean/Persistence `suite all` passed on Forge (`my01o9zx`, 42/42) and Fabric (`my01urtm`, 42/42). Distribution smoke (`smokeTest --loader all`, verification `my02o3g9`) passed on Forge (`my02ojj4-forge`) and Fabric (`my02tbib-fabric`) for base / TTS / Permissions / TTS+Permissions artifact combinations, including provider presence and organization-management gating. E2E dev launches load the optional Permissions addon through `e2e/gradle/prepare.init.gradle` without changing normal dev runs or GameTests. |
| Limits | Windows-only E2E evidence; Linux real-client/CI and standard-mode real-client suites not rerun. Audible playback and manual interactive UI click-through remain manual/unverified. |

Full evidence: [authorization-addon-verification.md](authorization-addon-verification.md).

## Dynamic Speech Milestone 2.5 J follow-up hardening — 2026-12-23

| Field | Result |
|---|---|
| Scope | PR #8 follow-up: mandatory `expectedRoles`, transactional archived-state removal revalidation for the J Web API, and single-snapshot authorization/list for members. |
| Environment | Windows 11 amd64; Temurin 17.0.21.1 (Gradle 8.8); Temurin 21 for E2E tool preparation; Node.js 26.14.0 browser fixture; Node.js 24.11.1 real-client E2E; Google Chrome 159.0.8154.113 |
| Commands | `./gradlew test --no-daemon`; `./gradlew build --no-daemon`; `./gradlew :forge:runGameTestServer --no-daemon`; `node e2e/speech-admin-browser.mjs`; `node e2e/verify.mjs e2eTest --loader forge --suite integration`; `node e2e/verify.mjs e2eTest --loader fabric --suite integration` |
| Java tests | 395 passed, 0 failed/errors/skipped (common 344, authorization-api 3, authorization-core 11, tts-addon 37). New tests verify omission and invalid `expectedRoles` (non-array, null, non-string, unknown role) return 400 without state/audit/revision changes; stale PUT/DELETE after another admin removed or changed the member return 409 without overwriting; archived organizations reject Web API member removal with 409 and a deterministic archive-inside-transaction race rejects removal without committing removal/audit; member list authorization and returned memberships are evaluated from one immutable `AuthorizationState` snapshot, so a state change after that snapshot cannot leak newer unauthorized members; denied/rejected operations leave state, audit and revision unchanged. |
| Forge GameTest | All 8 required tests passed. |
| Builds | Forge and Fabric main modules and both TTS addon modules built successfully. |
| Browser interaction | 19/19 steps passed with no uncaught page exceptions. Added assertions exercise missing/invalid `expectedRoles` rejection through the real authenticated WebUI handler, archived member removal rejection, and retained existing multi-role, stale-edit, permission-loss, archive two-step and 401 flows. |
| Real Minecraft Web RPC | Forge passed (verification `mxzsemxb`, 108.8 s) and Fabric passed (verification `mxzsh1zk`, 91.2 s). Both ran the updated `organization-member-admin-over-web-rpc` group including missing/invalid `expectedRoles` 400 responses, stale expected-role 409 with unchanged persisted roles, archived member removal 409 with membership retained, and archive request/confirm/replay checks. |
| Constraints | Existing RBAC, `ManagementState` v2, Web RPC method/authentication rules and shared `OrganizationArchiveConfirmations` were retained. The existing command overload without `expectedRoles` still preserves its prior OP recovery behavior; J Web API paths require `expectedRoles` and reject archived removal transactionally. No dependency, persistence format or resident process was added. |

## Dynamic Speech Milestone 2.5 J WebUI verification — 2026-12-23

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — J organization/member management WebUI |
| Environment | Windows 11 amd64; Temurin 17.0.21.1 (Gradle 8.8); Temurin 21 for E2E tool preparation; Node.js 26.14.0 for headless browser fixture; Node.js 24.11.1 for Minecraft E2E; Google Chrome 159.0.8154.113 |
| Commands | `./gradlew test --no-daemon`; `./gradlew build --no-daemon`; `./gradlew :forge:runGameTestServer --no-daemon`; `node e2e/speech-admin-browser.mjs`; `node e2e/verify.mjs e2eTest --loader forge --suite integration`; `node e2e/verify.mjs e2eTest --loader fabric --suite integration` |
| Java tests | 389 passed, 0 failed/errors/skipped (common 341, authorization-api 3, authorization-core 8, tts-addon 37). New `OrganizationAdminApiTest` covers authenticated/CSRF/OP-only create, duplicate/tombstoned ID rejection without mutation/audit, visible organization and server capability filtering without revision leakage, cross-organization 404/403 denial, multi-role preservation/change, transactional stale `expectedRoles` 409 with no audit/revision change for set and remove, offline target rejection, two-step archive request-no-mutation/actor binding/expiry/single use/OP-loss denial, removal revoking static Library/Dynamic Speech/world-object authorization, and shared Web/service state. `StandardOrganizationServiceTest` also verifies the core transactional conflict contract. |
| Forge GameTest | All 8 required tests passed (`:forge:runGameTestServer`, 2026-12-23). |
| Builds | Forge and Fabric main modules and both TTS addon modules built successfully. |
| Browser interaction | 19/19 steps passed with no uncaught page exceptions (`out/speech-admin-browser/result.json`). The existing 15 Dynamic Speech/Library/TTS steps passed unchanged; 4 J steps cover Viewer visibility and missing member/admin controls, OP creation and multi-role membership (`EDITOR`+`MANAGER`, role removal), archive request/expiry/confirm and single-use/other-OP rejection, OP-loss capability refresh, Manager full-role-set save with stale-screen 409 and retained draft, member removal revoking Dynamic Speech scope, manager permission revocation refresh, and organization 401 session expiry clearing state. |
| Real Minecraft Web RPC | Forge `integration` suite passed (verification `mxzr9kpg`, 111.6 s) and Fabric passed (`mxzrc1ye`, 111.5 s). Both ran the added `organization-member-admin-over-web-rpc` group over the real local WebUI and Minecraft Web RPC transport: non-OP command/Web creation denial, command→WebUI organization/membership reflection, WebUI multi-role update and removal reflected in persisted state/command output, stale `expectedRoles` 409 without overwrite, archive request/confirm with no mutation on request and audit on confirm, replay 403 and archived-organization mutation 409. |
| Notes and intermediate failures | The first local E2E attempts failed before running Minecraft because Node 26 is rejected by the runner and `MCTEST_JAVA21_HOME` was unset; Node 24.11.1 was installed via mise and JDK 21 configured. Subsequent integration attempts exposed two test/transport issues: the test assumed a second client (`PlayerTwo`) absent from the integration suite, and the initial UI used PUT for member updates while the existing Web RPC metadata allowlist accepts GET/POST/PATCH/DELETE. The integration flow was adjusted to the single connected player, and the UI now uses POST (handler still accepts PUT/POST/PATCH). Final Forge and Fabric runs passed. |
| Limits | Browser interaction uses the test-only loopback fixture with fixed unrelated Library/TTS responses; it does not prove audible playback or a manual in-game Visual click-through. Real Web RPC integration verifies HTTP/handler/service/persistence behavior on Forge and Fabric, while interactive browser→Minecraft Web RPC end-to-end remains covered separately by fixture + transport suite. Public grant (K), block transfer WebUI (L), complete retirement checks and approved single-asset resolution/playback remain open. |

## Dynamic Speech Milestone 2.5 I WebUI verification — 2026-12-22

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — I management WebUI |
| Environment | Windows 11 amd64; Temurin 17.0.21.1; Gradle 8.8; Node.js 26.14.0; Google Chrome 159.0.8154.113 |
| Commands | `./gradlew test --no-daemon`; `./gradlew build --no-daemon`; `./gradlew :forge:runGameTestServer --no-daemon`; `$env:ABS_JAVA17_HOME=...; node e2e/speech-admin-browser.mjs` |
| Java tests | 381 passed, 0 failed/errors/skipped (common 334, authorization-api 3, authorization-core 7, tts-addon 37). New `SpeechAdminAccessApiTest` covers `/api/speech/access` scope filtering, empty/archived/tombstoned visibility, Public grant expiry and per-entry capability flags. |
| Forge GameTest | All 8 required tests passed. |
| Builds | Forge and Fabric main modules and both TTS addon modules built successfully. |
| Browser interaction | 11/11 steps passed with no uncaught page exceptions. The script drives headless Chrome via CDP against the test-only loopback `SpeechAdminBrowserFixture`, which uses the real `SpeechAdminApiHandler`, `ManagementState`, `SpeechCatalog`, `PronunciationDictionary` and `SpeechAudioAssetStore` with fixed fixture responses only for the unrelated library/TTS screens. Steps cover Viewer/Editor/Reviewer/combined/Manager/OP differences, organization isolation, Public and ARCHIVED restrictions, lazy authorized preview and denied unapproved preview, empty-scope canonical creation, edit/submit/reject/re-edit/approve, old revision and old generation conflicts with draft preservation, A→B→A replacement old-review rejection, 404 row removal, 403 permission revocation, 401 session expiry, delayed scope-switch response isolation, and static Library/TTS dialog regression. |
| Evidence | Local result saved by the script under `out/speech-admin-browser/result.json` (generated output, not committed). No new frontend framework, production worker or production dependency was added; the fixture and Chrome driver are test-only. |
| Limits | The fixture's `/api/me`, static Library and TTS list endpoints are fixed UI-regression responses. This run did not exercise a live Minecraft client, real Web RPC transport, real providers or audible PCM playback. The browser script requires a local Chromium/Chrome/Edge executable (`ABS_BROWSER_PATH` can override discovery). |

## Dynamic Speech Milestone 2.5 I follow-up hardening — 2026-12-22

| Field | Result |
|---|---|
| Scope | Permission-loss display hardening, asynchronous edit-dialog identity, preview request control and regression coverage on PR #7 (`3c26ec0` follow-up). |
| Environment | Windows 11 amd64; Temurin 17.0.21.1 / 21.0.13.1; Gradle 8.8; Node.js 26.14.0 for browser fixture, Node.js 24.11.1 for Minecraft E2E; Google Chrome 159.0.8154.113. |
| Java / build / GameTest | `./gradlew test --no-daemon`: 381 passed (common 334, authorization-api 3, authorization-core 7, tts-addon 37), 0 failed/errors/skipped. `./gradlew build --no-daemon`: Forge/Fabric main and addon builds succeeded. `./gradlew :forge:runGameTestServer --no-daemon`: all 8 required tests passed. |
| Browser interaction | `node e2e/speech-admin-browser.mjs`: 15/15 steps passed, no uncaught page exceptions. Added checks: organization removal with multiple resources refreshes every visible row after 404; delayed and failed permission re-fetch clears old lists and ignores filter events; rapid clicks share one in-flight preview request; scope switch and screen close abort pending preview and discard late responses; delayed content save does not close or alter another dialog's contents; session expiry during concurrent preview/history requests invalidates state without exceptions or redisplay. |
| Real Minecraft Web RPC | `node e2e/verify.mjs e2eTest --loader forge --suite integration` passed (verification `mxy0kk11`, runner `mxy0kk8u-forge-b7c4b7`, 116.5 s). `--loader fabric` passed (verification `mxy0n4ww`, runner `mxy0n54d-fabric-d25457`, 217.9 s). Both ran the added `speech-admin-api-and-preview-over-web-rpc` assertion group through the real local WebUI and Minecraft Web RPC transport: access/capabilities, OP Catalog registration and approval, editor pronunciation create/edit/submit, editor review denial, OP review, global revision omitted for non-OP, exact approved Ogg preview bytes, and 404 for unapproved preview. The first added-scenario Forge attempt failed in the test assertion because it consumed a response body twice (`Body is unusable`); the assertion helper was corrected and both loaders then passed. |
| Notes | No production Java authorization or persistence contract changed. Preview request control uses one AbortController per fetch with no new resident worker or audio cache. The browser fixture still supplies fixed `/api/me`, Library and TTS screen data; real Library/TTS regression is covered by the existing integration scenario. |

## Real-client E2E Phase 4 — 2026-12-10

The approved primary entry is `node e2e/verify.mjs` with `test`, `gameTest`, `smokeTest`, `e2eTest` and `verifyAll`; Gradle retains lightweight `test` / `gameTest` aliases. The final Linux manual CI at `7b3e286` passes 276 unit tests, six actual Forge GameTests, 47 runner tests, four distribution-JAR combinations and 36 real-client assertion groups per loader. Earlier Linux runs accidentally discovered zero GameTests because of a source-directory case mismatch; they are excluded from overall acceptance and both entry points now reject zero tests. Windows has a prior complete successful run, but its latest full verification fails on Fabric distribution-client connection timeout, leaving later E2E stages explicitly unrun. This failure and the earlier unresolved Forge timeout remain visible. See [Phase 4 results, resources and limits](e2e-phase4-verification.md), [execution instructions](e2e-testing.md) and [the independently approved NightConfig packaging fix](nightconfig-packaging-verification.md).

## Real-client E2E Phase 2–3 — 2026-12-10

Both Windows loaders pass 36 named assertion groups covering isolated Clean/Persistence worlds, effective settings, ordinary Speaker/Controller operations, ownership transfer/cancellation, non-OP separation, server restart and client reconnection. Forge B→A completes in 261.0 seconds (5973.0 MiB sampled runtime RSS peak); Fabric A→B in 221.9 seconds (5233.5 MiB). Both verify three normal server exits without forced cleanup. A preceding Forge A→B run still timed out during connection; its cause remains unresolved and no automatic retry was added. At this historical checkpoint, Linux Minecraft and forged custom C2S payload rejection remained unverified. See [Phase 2–3 results and limits](e2e-phase2-3-verification.md). Subsequent Phase 4 approval and results are recorded above.

## Real-client E2E Phase 1 — 2026-12-10

Phase 1 is approved for pinned-source test-only MCTest builds. The dependency-free Node 24 runner prepares tools with JDK 21, exports ABS launch configurations with Java 17, ends Gradle, and directly starts isolated server/two-client processes. Node's built-in tests pass 34/34 on Windows and Linux, including cleanup RPC identity validation and stale process inventory. Both loaders' dependency preparation also succeeds from a clean Linux source extraction. The Windows Forge and Fabric minimum scenarios verify non-OP placement, GUI save/reopen, authoritative state, denial and permission-granted success, including normal process exit without forced cleanup. Fabric's raw shutdown failure was traced to Architectury Transformer's non-daemon classpath reader pool; a test-only main observes server termination before exiting the JVM. The Phase 0 Forge timeout root cause remains unresolved. Linux Minecraft and distribution-ABS runtime checks remain unverified. See [execution instructions](e2e-testing.md) and [the detailed evidence and limits](e2e-phase1-verification.md). This is the historical Phase 1 checkpoint; subsequent approval and results are recorded above.

## Real-client E2E Phase 0 — 2026-12-09

The merged main baseline (`01a8625`) passes the existing build, 276 rerun unit tests and all six Forge GameTests. An isolated Java 17 / Forge 47.4.10 PoC also verifies two non-OP clients, ordinary speaker placement, GUI save/reopen, authoritative NBT, another player's configuration/break denial and a successful save after granting access. This does not cover playback, transfers, restart persistence, distribution-JAR compatibility or Linux CI. At that stage, tool adoption and Phase 1 implementation required approval; the subsequent approval and results are recorded above. Exact tool source, commands, intermediate failures, resource measurements and the implementation proposal are in [the Phase 0 report](e2e-phase0.md).

## Authorization extraction final verification — 2026-12-07

| Check | Result |
|---|---|
| Baseline | HEAD 2b7317b477bedb7b78e47db9aa5ea23ddb74b960; Temurin 17.0.21+9; Gradle 8.8; clean build and 246 tests passed, plus six Forge GameTests. |
| Final full build | ./gradlew clean test build --no-daemon: all eight modules successful; 276 tests, 0 failures, 0 errors, 0 skipped (API 3/core 7/common 229/addon 37). |
| Pure modules | API/core compileJava, test and verifyIsolation with --rerun-tasks: successful; no Minecraft task starts. API depends only on java.base; core only on API/java.base, also confirmed by JDK 17 jdeps. |
| Forge integration | All six required GameTests passed with the corrected development packaging; a fresh full build was followed by another successful GameTest run. |
| Decision compatibility | A frozen test-only legacy evaluator is compared for over 50,000 permission decisions across actor kinds, malformed/unknown-provider descriptors, scopes, every role, role unions, organization isolation/lifecycle and Public OP modes. Exact allowed/code/message equality, grant expiry/revocation and cancellation are checked. The approved check/commit race correction has separate safe-behavior regressions. |
| Persistence and atomicity | v1 JSON fixture read/update/reopen, previous exact bytes, unchanged top-level schema fields, enum/grant/transfer data and recovery; latest-content merge; rejection and injected persistence failure preserve committed state. Existing Catalog/pronunciation and ownership tests remain. |
| Packaging | All 25 API/core classes present once in common/Fabric/Forge; zero in all three addon artifacts; no duplicate class entries, legacy test oracle, race tests or fixture in production artifacts. |
| Failed intermediate check | First development GameTest failed with NoClassDefFoundError for SpeechActorType. Pure outputs are now assembled into common before loader transformation. This was an extraction packaging issue, separate from the pre-existing authorization race. Corrected GameTest runs passed; the failed log is retained. |
| Manual / not verified | No interactive GUI, multi-client authorization/ownership transfer, real user-world restart or client audible-playback acceptance was performed. Existing GameTest and unit results do not imply those checks. |
| Evidence | docs/authorization-extraction-verification.md; local logs under out/authorization-extraction/. Review units: 4131dc7 (race), de84321 (Phase 2), 339fd53 (Phase 3), d471959 (Phase 4), 5e97a3f (Phase 5); the documentation commit records those exact code results. |

## Authorization extraction baseline and pre-existing race — 2026-12-07 (historical checkpoint)

This checkpoint precedes production changes for the approved authorization module extraction. HEAD remains `2b7317b477bedb7b78e47db9aa5ea23ddb74b960`. The extraction plan was the only untracked file at the start. No production Java or Gradle configuration was changed during this checkpoint.

| Field | Result |
|---|---|
| Environment | Windows amd64; Temurin OpenJDK 17.0.21+9; Gradle 8.8; Forge 1.20.1-47.4.10 |
| Baseline build | `./gradlew clean test build --no-daemon`: successful; all six existing modules built; 246 ordinary tests, 0 failures, 0 errors, 0 skipped (209 common, 37 addon). |
| Baseline GameTest | `./gradlew :forge:runGameTestServer --no-daemon`: successful; all six required tests passed. |
| Failed attempts | Initial sandboxed build could not acquire the user Gradle cache lock due to filesystem permissions. Retried with approved cache access. Offline GameTest failed because the existing Architectury transformer agent was not cached; the normal online retry succeeded. No project dependency was added. |
| Race characterization | `./gradlew :common:compileJava :common:test --tests '*ManagementAuthorizationRaceCharacterizationTest' --offline --no-daemon`: successful, 2 tests. Success means both existing unsafe interleavings were reproduced, not that they satisfy the desired security contract. |
| Evidence | Local logs retained under `out/authorization-extraction/baseline/`; JUnit XML under module build/test-results/test. The two new tests use the existing transaction seam to commit another operation after authorization but before mutation, with no sleeps, production changes, or relaxed existing assertions. |
| Post-characterization unit suite | ./gradlew :common:test :tts-addon:test --offline --no-daemon: successful; 248 tests (211 common, 37 addon), 0 failures/errors/skips. |
| Manual checks | None. No live multi-client exploit or concurrent server command execution was demonstrated. |
| Status at that checkpoint | Phase 2–5 had not started. The user subsequently approved the concurrency correction; final results are recorded above. |

The first characterization removes the acting player's Manager membership between authorization and commit. A fresh check then denies MEMBERSHIP_MANAGE, but the already-authorized service call still commits a Builder membership and an audit record. The second archives the organization in the same gap; a fresh check returns ORGANIZATION_ARCHIVED, but the pending membership mutation still commits. Both resulting snapshots survive reopening. These are pre-existing check/commit races, independent of module extraction. The current Store atomically commits state and audit; that guarantee does not encompass the earlier service authorization check.

Recommended decision: revalidate authorization and lifecycle preconditions against the current state inside the update transaction, and abort the pending update if no longer allowed. Preserve the intervening operation and its audit/revision, and add no state/audit/revision for the rejected operation. This changes the result of the demonstrated race cases from success to denial; the user subsequently approved exactly this correction. Ordinary non-racing cases must still match the frozen legacy behavior. The original unsafe interleavings remain recorded here; their tests now assert safe rejection.



## Public grant comma parser correction — 2026-08-09

The grant command now accepts unquoted comma-separated permissions and an optional trailing duration, matching the documented command examples.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Public grants UX correction |
| Commit | `94619e0` |
| Date | 2026-08-09 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | `./gradlew :common:test --no-daemon`; `git diff --check` |
| Passed | Regression tests verify `SPEECH_SYNTHESIZE,PREPARATION_JOB_MANAGE 120` parses as two permissions and a 120-minute duration; omitted duration defaults to 60 minutes. |
| Failed | 0 |
| Skipped | Interactive command-tree check in the running Forge/Fabric instance remains manual. |
| Manual checks | User retested the rebuilt instance: unquoted comma-separated permissions and trailing `120` minutes were accepted, the grant was created, and `public list` displayed the actor, permissions and wall-clock expiry. |
| Known limitations | The running game must load the rebuilt JAR; command registration is server-start scoped. |
| Evidence / CI URL | Local Gradle test output in this Codex task; no CI URL is available until pushed |

## OP-controlled Public grants — 2026-08-07

This checkpoint adds audited, time-bounded Public grants for Player, Automation and Integration actors.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Public grants |
| Commit | `2310a02` |
| Date | 2026-08-07 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | `./gradlew :common:test --no-daemon`; `git diff --check` |
| Passed | Common tests passed, including create/list/revoke audit coverage, non-OP denial, anonymous/system denial and rejection of world-object permissions. The command tree compiles with player, automation, integration, list and revoke surfaces. |
| Failed | 0 |
| Skipped | Interactive multiplayer command checks and integration-adapter execution remain manual. |
| Manual checks | User confirmed OP grant creation and listing in-game on 2026-08-10. Output showed `INTEGRATION/cc_tweaked/computer-7`, both permissions and the expected `+09:00` expiry. Revoke, non-OP denial and expiry enforcement remain manual. |
| Known limitations | Administration is OP-only for now. Public-specific manager delegation and CC:Tweaked/LuckPerms adapters remain future work. |
| Evidence / CI URL | Local Gradle test output in this Codex task; no CI URL is available until pushed |

## Review provenance persistence — 2026-08-07

This checkpoint records the latest Catalog and pronunciation review decision on the entry itself while retaining the full audit event in the atomic management snapshot.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Review provenance |
| Commit | `58f2b6c` |
| Date | 2026-08-07 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | `./gradlew :common:test --no-daemon`; `git diff --check` |
| Passed | Common test suite passed, including a reopen test for Catalog and pronunciation provenance (reviewer actor, authorization scope, timestamp and optional reason). OP WebUI responses serialize reviewer type and scope without exposing the player's UUID. |
| Failed | 0 |
| Skipped | Interactive browser review of the new provenance fields remains manual. |
| Manual checks | None yet. |
| Known limitations | The existing OP-only WebUI remains the mutation boundary; organization-scoped grants and organization administration WebUI are separate remaining Milestone 2.5 work. |
| Evidence / CI URL | Local Gradle test output in this Codex task; no CI URL is available until pushed |

## Configurable Public ownership and login default — 2026-08-06

This checkpoint makes Public world-object authority and the unselected login placement owner explicit world configuration rather than hard-coded OP-only/Personal behavior.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Public ownership policy configuration |
| Commit | `89d2e8b` |
| Date | 2026-08-06 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Fabric Loader 0.19.3; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | `./gradlew :common:test build --no-daemon`; XML result aggregation; `./gradlew :forge:runGameTestServer --no-daemon`; `git diff --check` |
| Passed | 240 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; all six required Forge GameTests passed while loading the generated default ownership config. Tests cover missing/invalid/configured TOML, open Public Player operations, OP-only Public denial, operator override, open Public default for both actor classes and safe Personal fallback for non-OP under the contradictory Public-default/OP-only combination. |
| Failed | 0 final automated checks |
| Skipped | Interactive restart checks for all four `public_requires_op` × `default_placement_owner` combinations, management-terminal choices, command selection, Public configuration/break/transfer and multiplayer isolation remain manual. |
| Manual checks | User accepted immediate Sneak-use cycling and requested configurable Public OP restriction plus Personal/Public login defaults. |
| Known limitations | Configuration is world-scoped at `serverconfig/abs-authorization.toml` and reloads only on server restart. Open Public deliberately grants every Player all world-object operations; use OP-only mode on servers where Public objects must be protected. Changing an existing world from open to OP-only immediately removes non-OP access to existing Public objects after restart. |
| Evidence / CI URL | User design decision, local build/test XML and Forge GameTest log in this Codex task; no CI URL is available until pushed |

## Ownership management terminal — 2026-08-06

This checkpoint adds the in-game management item for session-scoped placement ownership and read-only organization/ROLE inspection.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Ownership management terminal |
| Commit | `0caba2a` |
| Date | 2026-08-06 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Fabric Loader 0.19.3; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | JSON resource inspection; `./gradlew :common:compileJava :common:compileTestJava`; `./gradlew :common:test build --no-daemon`; `./gradlew :forge:runGameTestServer --no-daemon`; XML result aggregation; production JAR entry inspection; `git diff --check` |
| Passed | 234 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; all six required Forge GameTests passed. Both production loader JARs contain the item model and localized resources. The client/server terminal state, bounded 256-option list, server-revalidated selection and disconnect cleanup compile for both loaders. |
| Failed | 0 final automated checks |
| Skipped | Interactive Forge and Fabric checks of Creative-tab registration, tooltip, ordinary-use screen opening, ROLE/disabled-scope rendering, selection application, Sneak-use cycling, block placement, command-to-session conversion and logout reset remain manual. |
| Manual checks | User requested an item-based selector after accepting the command selection and ownership-transfer UX. No interactive check of this new item has yet been reported. |
| Known limitations | Organization membership editing remains command-only. The item has no survival recipe and temporarily reuses Minecraft's writable-book texture; a dedicated texture and recipe are deferred until the interaction is accepted. The screen shows at most 254 organizations plus Personal and Public. |
| Evidence / CI URL | Local build/test XML, production JAR inspection and Forge GameTest log in this Codex task; no CI URL is available until pushed |

## Ownership-transfer post-operation refresh — 2026-08-06

This correction makes successful and rejected transfer operations visibly settle in the open ownership screen instead of leaving the pre-operation request and controls in place.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Ownership-transfer UI response correction |
| Commit | `e76e407` |
| Date | 2026-08-06 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Fabric Loader 0.19.3; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | `./gradlew :common:compileJava :common:compileTestJava`; `./gradlew :common:test build --no-daemon`; `git diff --check` |
| Passed | 233 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built. The transfer screen now compiles with mutable server snapshots, in-flight button disabling, failure restoration and post-operation widget rebuilding for both loader artifacts. |
| Failed | The prior screen forwarded the server's refreshed access snapshot only to its hidden parent and therefore continued showing the completed request and old buttons. Corrected in `e76e407`. |
| Skipped | Interactive confirmation of request, accept, reject and cancel transitions in both Speaker and Controller screens remains manual because the automated suite has no client GUI driver. |
| Manual checks | User confirmed the operations functioned but reported that the unchanged screen made acceptance ambiguous. |
| Known limitations | A successful operation depends on the following authoritative access snapshot to settle the controls; if that packet is lost, the success response remains visible and controls stay disabled until the screen is reopened. Minecraft's ordered connection normally delivers both packets together. |
| Evidence / CI URL | User feedback and local build/test output in this Codex task; no CI URL is available until pushed |

## Transfer authority and placement ownership UX — 2026-08-05

This checkpoint makes pending transfer authority explicit, removes player UUIDs from ordinary ownership UI, and changes command placement selection to a visible wall-clock lifetime.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Transfer authority and placement ownership UX |
| Commit | `cd58bf2` |
| Date | 2026-08-05 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Fabric Loader 0.19.3; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | `./gradlew :common:compileJava :common:compileTestJava`; `./gradlew :common:test build --no-daemon`; `./gradlew :forge:runGameTestServer --no-daemon`; XML result aggregation; `git diff --check` |
| Passed | 233 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; all six required Forge GameTests passed. The shared client/server packet contract compiles with transfer source/target display labels, per-action capability flags and expiry. |
| Failed | 0 final automated checks |
| Skipped | Two-player visual verification that the target alone can accept/reject, the source alone can cancel, offline cached player names contain no UUID, optional duration commands report the intended local-offset expiry, and both ABS blocks show the selected owner after placement remain manual. |
| Manual checks | User accepted the preceding separated transfer screen and confirmed that the former five-minute placement selection was rejected after expiry. The new authority labels, disabled actions, 30-minute default and placement action-bar label have not yet been checked interactively. |
| Known limitations | The management item is a documented follow-up. Its proposed server-side selection lasts until change or logout and its ordinary-use screen may also expose organization inspection and management. Commands remain the implemented selector in this checkpoint. |
| Evidence / CI URL | User feedback, local build/test XML and Forge GameTest log in this Codex task; no CI URL is available until pushed |

## Ownership-transfer screen separation — 2026-08-05

This checkpoint makes transfer creation and pending-request processing visually distinct without changing authorization or transfer semantics.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Ownership-transfer UI clarification |
| Commit | `7fe4fd0` |
| Date | 2026-08-05 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Fabric Loader 0.19.3; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | `./gradlew :common:test build --no-daemon`; `git diff --check` |
| Passed | 233 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built. The client screen compiles for both loader artifacts with distinct request and pending-request headings, dividers and grouped actions. |
| Failed | 0 final automated checks |
| Skipped | Interactive visual inspection at common GUI scales, request creation, request-ID copy, accept, cancel and reject remain manual client checks. |
| Manual checks | User identified that the previous screen mixed request creation and approval actions without a visible boundary. |
| Known limitations | The target-kind values and current-owner label remain English. Placement-scope lifetime and a selector item are explicitly undecided and unchanged. |
| Evidence / CI URL | User feedback and local build/test output in this Codex task; no CI URL is available until pushed |

## Fabric placement prediction and guide messaging correction — 2026-08-05

Initial Fabric acceptance found that ABS block placement skipped the predicted hand animation and that GuideME messaging implied an unavailable Fabric installation path.

| Field | Result |
|---|---|
| Milestone | Cross-cutting Fabric client compatibility correction |
| Commit | `508fe01` |
| Date | 2026-08-05 (Asia/Tokyo) |
| Environment | User Fabric client plus local Windows 11 amd64 verification; Minecraft 1.20.1; Fabric Loader 0.19.3; Forge 47.4.10; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | `./gradlew :common:test build --no-daemon`; `./gradlew :forge:runGameTestServer --no-daemon`; `lychee --offline docs/in-game-guide.md`; `git diff --check` |
| Passed | 233 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; all six required Forge GameTests passed; documentation link validation passed. Fabric is compiled with the client placement callback passing before server-only ownership validation, and loader-specific `/abs help` and `/abs guide` branches compile. |
| Failed | The prior Fabric client build cancelled ABS placement during client prediction because the shared event rejected `LocalPlayer` as a non-`ServerPlayer`; the server placement then appeared later without a hand swing. The prior help text also suggested GuideME without stating that no Minecraft 1.20.1 Fabric build exists. Corrected in `508fe01`. |
| Skipped | Interactive Fabric retest of Speaker and Controller hand animation, server rejection of an invalid placement selection, both command messages and the GitHub click target remains pending. |
| Manual checks | User confirmed `/abs help` worked and reported that only ABS blocks visibly bypassed the normal placement animation on Fabric. |
| Known limitations | Headless GameTest cannot observe Fabric client prediction or arm animation. Server-side placement authorization remains covered indirectly by the unchanged ownership/GameTest paths and requires the listed Fabric client retest for final acceptance. |
| Evidence / CI URL | User-provided Fabric observation and local build/GameTest output in this Codex task; no CI URL is available until pushed |

## GuideME navigation tree correction — 2026-08-05

Manual client acceptance showed that the guide content rendered while the left navigation column remained empty. This checkpoint registers the missing root node and protects the full tree structure.

| Field | Result |
|---|---|
| Milestone | Cross-cutting in-game documentation navigation correction |
| Commit | `ec08af1` |
| Date | 2026-08-05 (Asia/Tokyo) |
| Environment | User Forge client plus local Windows 11 amd64 verification; Minecraft 1.20.1; Forge 47.4.10; GuideME 20.1.5; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | GuideME `v20.1.5` source inspection through `gh api`; `./gradlew :common:test --no-daemon`; XML result aggregation; `./gradlew build --no-daemon`; `lychee --offline docs/in-game-guide.md common/src/main/resources/assets/abs/guides/abs/guide/*.md`; `git diff --check` |
| Passed | 233 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; 10 guide/document links passed. `GuideNavigationResourcesTest` requires one parentless `index.md` navigation root and all eight `parent: index.md` child pages. |
| Failed | The prior manual client build displayed no navigation entries because `index.md` lacked navigation frontmatter; GuideME omitted the root and treated all children as having an unknown parent. Corrected in `ec08af1`. |
| Skipped | User retest of the rendered left navigation tree remains pending. |
| Manual checks | The supplied screenshot confirms correct Japanese body rendering and an empty reserved navigation column, consistent with the inspected GuideME tree-builder behavior. |
| Known limitations | The first hierarchy is one `Audio Bounds System` root with eight direct children. More category nodes and page-specific icons may be added after the corrected tree is visually accepted. |
| Evidence / CI URL | User-provided screenshot and local build/test output in this Codex task; no CI URL is available until pushed |

## GuideME client command correction — 2026-08-05

Manual client acceptance found an upstream documentation/runtime command-order mismatch. This checkpoint follows the GuideME 20.1.5 command tree and adds an isolated no-GuideME Forge run.

| Field | Result |
|---|---|
| Milestone | Cross-cutting in-game documentation client correction |
| Commit | `90048ed` |
| Date | 2026-08-05 (Asia/Tokyo) |
| Environment | User Forge client plus local Windows 11 amd64 verification; Minecraft 1.20.1; Forge 47.4.10; GuideME 20.1.5; Gradle 8.8; Eclipse Temurin 17.0.20 |
| Commands | `gh api` inspection of GuideME tag `v20.1.5`; `./gradlew :common:test build -Pguideme_dev_runtime=false --no-daemon`; `./gradlew :forge:runGameTestServer -Pguideme_dev_runtime=false --no-daemon`; `./gradlew :forge:tasks --all -Pguideme_dev_runtime=false --no-daemon`; `javap`; `lychee --offline docs/in-game-guide.md`; `git diff --check` |
| Passed | The guide is registered; Japanese renders correctly; holding `G` opens the guide; ownership and transfer links work; `/abs help` works. GuideME-disabled full build and all six Forge GameTests passed. Gradle exposes `runClientNoGuideMe`, and the compiled click target is `/guidemec abs:guide open`. |
| Failed | The original manual `/abs guide` click failed because ABS used the documented `/guidemec open abs:guide` order, while GuideME 20.1.5 registers `guidemec <guide> open`. The target is corrected in `90048ed`. |
| Skipped | User retest of the corrected `/abs guide` click and interactive `runClientNoGuideMe` fallback remains pending. |
| Manual checks | User supplied the client log showing the original incomplete-command marker and confirmed that permission level did not affect it. The same run confirmed `G`, Japanese rendering, ownership/transfer navigation and `/abs help`. |
| Known limitations | GuideME has no generic installed-guide listing screen; AE2 provides its own entry point. A reused GameTest world warned about removal of `guideme:guide` when the optional mod was disabled, so the new no-GuideME client task uses the separate `forge/run-client-no-guideme` directory. |
| Evidence / CI URL | User-provided client log and local build/GameTest output in this Codex task; no CI URL is available until pushed |

## In-game GuideME manual checkpoint — 2026-08-05

This checkpoint adds an optional Forge GuideME manual, loader-independent help fallback and the accepted `DISABLED` authorization-mode contract.

| Field | Result |
|---|---|
| Milestone | Cross-cutting in-game documentation checkpoint before Dynamic Speech Milestone 3 |
| Commit | `7a7da27` |
| Date | 2026-08-05 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Fabric Loader 0.19.3; GuideME 20.1.5; Gradle 8.8; Eclipse Temurin 17.0.20 selected explicitly through `JAVA_HOME` |
| Commands | `./gradlew build --no-daemon`; `./gradlew :common:test :tts-addon:test --rerun-tasks --no-daemon`; XML result aggregation; `./gradlew :forge:runGameTestServer --no-daemon`; `lychee --offline docs/in-game-guide.md common/src/main/resources/assets/abs/guides/abs/guide/*.md`; `jar tf` for the Forge and Fabric production JARs; `git diff --check` |
| Passed | 232 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; all six required Forge GameTests passed with `guideme-20.1.5.jar` loaded; 10 Markdown links passed; `abs:guide` plus all nine pages are present in both Forge and Fabric JARs; compiled commands contain `/abs help`, `/abs guide` and the `abs:guide` client-open target. |
| Failed | 0 final automated checks |
| Skipped | Interactive Forge client rendering, navigation/search click-through, Speaker/Controller tooltip `G` lookup, and the without-GuideME client fallback remain manual because the headless GameTest has no client UI. |
| Manual checks | Inspected both production JAR entry lists and the compiled command class. Confirmed GuideME is `modRuntimeOnly` for Forge development and `mandatory = false` in Forge metadata, with no Fabric dependency or Java API reference. |
| Known limitations | GuideME 20.1.5 is Forge-only on Minecraft 1.20.1, so Fabric uses `/abs help`. The initial guide content is Japanese; English translation pages and illustrated 3D scenes remain follow-up work. Simplified authorization modes, including `DISABLED`, are documented contracts and are not implemented yet. |
| Evidence / CI URL | Local build, test, JAR inspection and Forge GameTest output in this Codex task; no CI URL is available until pushed |

## Dynamic Speech Milestone 2.5 Destructive confirmation checkpoint — 2026-08-05

This checkpoint makes organization archive a confirmed destructive operation and removes the final block-target input from transfer acceptance.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Archive confirmation and object-ID location |
| Commit | `b8d7c10` |
| Date | 2026-08-05 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Gradle 8.8; Eclipse Temurin 17 selected explicitly through `JAVA_HOME` |
| Commands | `.\\gradlew.bat :common:test`; `.\\gradlew.bat test build --no-daemon`; `.\\gradlew.bat :forge:runGameTestServer --no-daemon`; XML result aggregation; `git diff --check` |
| Passed | 232 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; all six required Forge GameTests passed. New tests verify archive confirmations are actor/organization bound, single-use, reason preserving and expired at the exact 60-second boundary. |
| Failed | 0 final automated checks |
| Skipped | Manual click-through of the archive confirmation component; requestId-only acceptance with the target chunk loaded and unloaded; GameTest does not execute interactive Brigadier chat components |
| Manual checks | Confirmed the first archive command performs no management-state mutation, confirm rechecks current OP authority, tokens clear at server lifecycle boundaries, and transfer lookup validates that the registered loaded BlockEntity still has the request's immutable object ID. |
| Known limitations | Object-ID location is deliberately limited to loaded chunks. A request remains valid when its object is unloaded, but accept/override reports that the target chunk must be loaded before completion. LuckPerms and simplified authorization modes are proposed contracts only, not implemented in this checkpoint. |
| Evidence / CI URL | Local command and Forge GameTest output in this Codex task; commit is local and no CI URL is available until pushed |

## Dynamic Speech Milestone 2.5 Organization authority correction — 2026-08-05

This checkpoint corrects a command-layer OP bypass found by manual multiplayer testing and simplifies ownership transfer discovery and targeting.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Organization authority correction and transfer discovery |
| Commit | `c4ca1e0` |
| Date | 2026-08-05 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Gradle 8.8; Eclipse Temurin 17 selected explicitly through `JAVA_HOME` |
| Commands | repeated `.\\gradlew.bat :common:test`; `.\\gradlew.bat test build --no-daemon`; `.\\gradlew.bat :forge:runGameTestServer --no-daemon`; XML result aggregation; `git diff --check` |
| Passed | 230 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; all six required Forge GameTests passed. New tests verify source/target/OP visibility of active requests, isolation from unrelated actors, and that an expired pending request neither appears active nor blocks a replacement. Existing service tests verify non-OP organization create/archive denial. |
| Failed | 0 final automated checks |
| Skipped | Manual retest with a dedicated non-OP client, command Tab-completion, look-target selection and Transfer-screen automatic pending-request selection |
| Manual checks | User demonstrated that non-OP create/archive was incorrectly allowed before this correction. Code inspection located the bypass at the command adapter passing literal `true` instead of the source OP state; both paths now pass `isOperator(source)` to the already-tested fail-closed service. |
| Known limitations | Command-adapter permission wiring does not yet have a Brigadier integration harness; service authority is unit tested and this exact wiring requires the listed manual retest. Only one active transfer per object is allowed, so the block GUI auto-selects at most one request. |
| Evidence / CI URL | User-provided multiplayer result and local command/GameTest output in this Codex task; commit is local and no CI URL is available until pushed |

## Dynamic Speech Milestone 2.5 Ownership management UX checkpoint — 2026-08-05

This checkpoint removes client-side ownership guessing and makes organization and world-object authorization visible and actionable in commands and block configuration screens.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Ownership management UX and save acknowledgement |
| Commit | `909687b` |
| Date | 2026-08-05 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Gradle 8.8; Eclipse Temurin 17 selected explicitly through `JAVA_HOME` |
| Commands | repeated `.\\gradlew.bat :common:test`; `.\\gradlew.bat test build --no-daemon`; `.\\gradlew.bat :forge:runGameTestServer --no-daemon`; `git diff --check` |
| Passed | 228 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; all six required Forge GameTests passed. Organization-management coverage now includes Manager-only member listing and denial for a Builder. Compilation covers the new bounded access/result packets and client screens. |
| Failed | 0 final automated checks |
| Skipped | Manual dedicated-server GUI checks with two authenticated non-OP players: live owner-name display, permission revocation while a screen is open, save denial retention, requestId clipboard copy and target-side transfer acceptance |
| Manual checks | Inspected the C2S handlers to confirm distance, current BlockEntity identity and current authorization are rechecked for access, save and every transfer action. Confirmed Save screens close only after an explicit successful S2C result; denial is retained in the screen and also sent to the action bar. |
| Known limitations | The block GUI manages ownership transfer but organization creation/membership remains command-based. Personal GUI targets accept an online player name or UUID. Public ownership management remains OP-only until Public grants receive a management surface. |
| Evidence / CI URL | Local command and Forge GameTest output in this Codex task; commit is local and no CI URL is available until pushed |

## Dynamic Speech Milestone 2.5 Organization ownership operations checkpoint — 2026-08-05

This checkpoint makes organization membership, placement ownership and two-sided ownership transfer executable from the dedicated server command surface while retaining server-authoritative validation.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Organization and world ownership operations |
| Commit | Core operations `360c6f2`; placement-contract alignment `f9f17be`; copyable request ID `c12bd18` |
| Date | 2026-08-05 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Gradle 8.8; Eclipse Temurin 17 selected explicitly through `JAVA_HOME` |
| Commands | `.\\gradlew.bat :common:test`; `.\\gradlew.bat test --no-daemon`; `.\\gradlew.bat build --no-daemon`; final combined `.\\gradlew.bat test build --no-daemon`; `.\\gradlew.bat :forge:runGameTestServer --no-daemon`; XML result aggregation; `git diff --check` |
| Passed | 228 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; all six required Forge GameTests passed. New coverage verifies audited organization creation/archive/membership authority, non-reusable organization IDs, transfer source/target authorization, expiry, stale-revision rejection, idempotent acceptance recovery, audited OP override and deterministic completed-transfer reconciliation. |
| Failed | 0 final automated checks |
| Skipped | Manual multiplayer command checks for organization membership, persistent placement selection, expired selection rejection, target acceptance and OP recovery; a headless GameTest does not model two authenticated players |
| Manual checks | Reviewed every new operation to confirm current server-side authorization is checked at execution time. Confirmed transfer completion commits `management-state.json` before applying BlockEntity NBT and first server tick reconciles a committed-but-unapplied completion. Confirmed invalid explicit placement selection cancels placement rather than silently changing ownership to Personal. |
| Known limitations | Organization and ownership operations currently use commands; authenticated WebUI screens are pending. Public placement/transfer acceptance is OP-only until Public management grants have an operation surface. Static Audio Library ownership and explicit Catalog/reviewer provenance remain pending. |
| Evidence / CI URL | Local command and Forge GameTest output in this Codex task; commits are local and no CI URL is available until pushed |

## Dynamic Speech Milestone 2.5 World Object ownership checkpoint — 2026-08-04

This checkpoint replaces Speaker and Audio Controller owner UUIDs with the accepted scoped world-object identity and applies server-authoritative operation checks.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — World Object identity and authorization enforcement |
| Commit | `3bcea0c` |
| Date | 2026-08-04 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Gradle 8.8; Eclipse Temurin 17 selected explicitly through `JAVA_HOME` |
| Commands | `.\\gradlew.bat test --no-daemon`; `.\\gradlew.bat build --no-daemon`; `.\\gradlew.bat :forge:runGameTestServer --no-daemon`; XML result aggregation; `git diff --check` |
| Passed | 214 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; all six required Forge GameTests passed. Coverage includes unique placement identity, revision-checked transfer value semantics, all owner-kind NBT round trips, malformed ownership fail-closed behavior, Builder configure/trigger separation, same-owner/Public link compatibility and cross-organization rejection. GameTest verifies Speaker and Controller object ID/owner/revision NBT restoration and same-owner Controller playback. |
| Failed | 0 final automated checks |
| Skipped | Manual two-player configure/trigger/break checks, placement-scope selection and completed ownership transfer; the latter two are not implemented in this checkpoint |
| Manual checks | Inspected all C2S configuration and trigger handlers, Speaker shift-trigger, block break event, placement callback, Controller link save and playback/stop paths for centralized permission or owner-compatibility checks. Confirmed TOML writes ownership only as a human-readable snapshot and never imports it. |
| Known limitations | Placement currently defaults to Personal; Organization/Public selection UI is pending. Static Audio Library references do not yet carry `StaticAudioOwnership`. Organization/Public client screens may appear editable before the server rejects an unauthorized save. Command-created ownerless objects require OP recovery. |
| Evidence / CI URL | Local command and Forge GameTest output in this Codex task; commit is local and no CI URL is available until pushed |

## Dynamic Speech Milestone 2.5 Runtime authorization checkpoint — 2026-08-04

This checkpoint makes the previously unauthenticated Runtime Speech contract inaccessible without a current server-issued capability.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Runtime Access Handle enforcement |
| Commit | `425792a` |
| Date | 2026-08-04 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Gradle 8.8; Eclipse Temurin 17 selected explicitly through `JAVA_HOME` |
| Commands | `.\\gradlew.bat :common:test --no-daemon`; `.\\gradlew.bat test --no-daemon`; `.\\gradlew.bat build --no-daemon`; XML result aggregation; `lychee docs/*.md`; `git diff --check` |
| Passed | 208 ordinary tests, 0 failed, 0 errors, 0 skipped; all six modules built; four Markdown links passed. Coverage includes Public anonymous resolution-only behavior, membership removal taking effect on an existing handle, Archived synthesis/mutation denial, unknown/Tombstoned issuance denial, narrow automation grants, foreign/expired handle rejection, submitter/manager/OP cancellation, dynamic-cache synthesis permission and Runtime fail-closed behavior. |
| Failed | 0 final automated checks |
| Skipped | Forge GameTest, active in-flight cancellation and manual multiplayer authorization; the completed-request cancellation below verifies only the idempotent no-op path |
| Manual checks | User verified in Minecraft that the handle-backed OP command returned `READY` with `CACHED_DYNAMIC_SYNTHESIS,SUBTITLE_ONLY`, then prepared request `d98bffcd-f33c-44bc-8908-febea93e829c` through `CACHED_DYNAMIC_SYNTHESIS`, met its deadline and returned immutable asset `abs-speech:sha256:0faeb1d0c69aaeeeb0ade34bf9606c91a856c379de106c4d2b517c9450467c1f` with `SYNTHESIS_CACHE_HIT`. Cancelling the already completed request was accepted as the specified harmless no-op. Code inspection also confirmed all three Runtime operations require `SpeechAccessHandle`, handle constructors and token/scope internals are not public, handles do not implement `Serializable`, and management persistence has no handle DTO or field. |
| Known limitations | Prepared approved-Catalog resolution is Milestone 3, so resolution-only actors currently receive subtitle fallback rather than dynamic synthesis audio. Speaker/Controller ownership, placement selection, transfer execution and organization management UI remain. |
| Evidence / CI URL | User-provided Minecraft log and local command output in this Codex task; commit is local and no CI URL is available until pushed |

## Dynamic Speech Milestone 2.5 implementation checkpoint — 2026-08-04

This is an implementation checkpoint, not the Milestone 2.5 exit record. It covers the Core authorization vocabulary and unified persistence boundary only.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Core authorization and atomic management-state checkpoint |
| Commit | Core contracts `a20cc9b`; unified persistence `a763af6` |
| Date | 2026-08-04 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Gradle 8.8; Eclipse Temurin 17 selected explicitly through `JAVA_HOME` |
| Commands | `.\\gradlew.bat :common:test --no-daemon`; `.\\gradlew.bat test --no-daemon`; `.\\gradlew.bat build --no-daemon`; XML result aggregation; `lychee docs/*.md`; `git diff --check` |
| Passed | Organization/scope/owner invariants; role expansion; company-specific scoped Semantic ID persistence identity; short-lived opaque handle behavior; grant time bounds; ownership-transfer invariants; state/audit atomic commit; previous-generation retention; reload; corrupt-state fail-closed behavior; organization deletion and tombstone reuse rejection; all authorization scope shapes; Catalog/pronunciation unified persistence and atomic revision invalidation. Full project result: 199 tests, 0 failed, 0 errors, 0 skipped; all six modules built; four Markdown links passed. |
| Failed | 0 final automated tests |
| Skipped | Forge GameTest and manual multiplayer checks; no world BlockEntity or UI behavior changes are claimed by this checkpoint |
| Manual checks | Inspected persisted JSON to confirm Catalog and pronunciation are nested in `management-state.json`, access handles are absent by construction, audit events are appended by the store rather than supplied in mutable content, and the previous snapshot has the immediately preceding revision |
| Known limitations | Runtime Speech does not yet require the access handle; Catalog/pronunciation review provenance is not yet explicit; Speakers and Controllers still use legacy owner UUID behavior; placement, acceptance and management UI are not implemented |
| Evidence / CI URL | Local command output in this Codex task; commits are local and no CI URL is available until pushed |

New world persistence for this checkpoint:

```text
abs_speech/management-state.json
abs_speech/management-state.previous.json
```

Because ABS is unreleased, the prior standalone `catalog.json` and `pronunciation-dictionary.json` formats are intentionally not migrated or read.

## Dynamic Speech Milestone 2.5 design gate — 2026-08-04

This record covers normative design acceptance only. Milestone 2.5 implementation and its executable exit record have not started.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech Milestone 2.5 — Organization, authorization and world ownership design gate |
| Commit | Initial proposal `9f95444`; externally reviewed normative revision `0883f05` |
| Date | 2026-08-04 (Asia/Tokyo) |
| Environment | Documentation review in the Windows 11 development workspace; no runtime environment was required |
| Commands | `lychee docs/*.md`; `git diff --check` |
| Passed | External architectural review accepted the central model and identified eight contract corrections; all eight were resolved; four local Markdown links passed; whitespace validation passed |
| Failed | 0 final documentation checks |
| Skipped | Gradle tests, build, GameTest and manual Minecraft checks because this record changes normative documentation only and claims no Milestone 2.5 implementation |
| Manual checks | Compared the review against current Speaker/Controller UUID ownership, OP-only Speech API, Runtime API, Catalog/pronunciation persistence and the proposed Actor/Public/Organization model |
| Known limitations | Runtime code still has request-only access, world blocks still store owner UUIDs, Dynamic Speech administration remains OP-only, and no organization, tombstone, transfer, audit transaction or placement selector is implemented yet |
| Evidence / CI URL | External review text attached to this Codex task and local document checks; no CI URL because the commits are not pushed |

Resolved review findings:

- Personal static Audio Library ownership is separate from Public/Organization Dynamic Speech scope;
- `AuthorizationScope` is a sealed hierarchy with per-object world scope;
- access handles are short-lived and prohibited from all persistence;
- Archived organizations may play prepared assets but cannot synthesize or mutate;
- organizations end as permanent, non-reusable tombstones rather than being deleted;
- audit events and management mutations commit in one atomic snapshot with a retained previous generation and export support;
- Viewer sees approved data only, while Reviewer receives pending/rejected candidates and history;
- ownership transfer has expiration, revision checks, target acceptance and audited OP override.

## Dynamic Speech Milestone 2 — 2026-08-04

This is the canonical final result for canonical keys, Catalog snapshots, pronunciation revisions, Catalog-aware GC and the operator review WebUI.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech / Manual Provider Milestone 2 — canonical keys, Catalog and pronunciation |
| Commit | Core persistence `0b5cf83`; operator API/WebUI `566ceaf`; based on Milestone 0/1 commit `cc642d0` |
| Date | 2026-08-04 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Gradle 8.8; Eclipse Temurin 17.0.20 selected explicitly through `JAVA_HOME` |
| Commands | `node --check common/src/main/resources/webui/app.js`; `./gradlew :common:test`; `./gradlew test build`; `./gradlew :forge:runGameTestServer` |
| Passed | JavaScript syntax check; 185 ordinary Gradle tests; all six modules built; all six required Forge GameTests |
| Failed | 0 final verification commands |
| Skipped | Manual browser layout/interaction, multiplayer OP rejection and real Catalog Ogg listening; these require the user's running Minecraft/WebUI environment |
| Manual checks | Inspected exact canonical bytes, persisted key ID verification, schema gates, atomic replacement order, synthesized/manual status separation, GC namespace boundaries, online-OP authorization, CSRF policy and DOM ID wiring. User separately confirmed the preceding Runtime requestId click-to-copy presentation. |
| Known limitations | Prepared Catalog resolution belongs to Milestone 3. Snapshot recovery/history and runtime storage-capacity checks remain. Dictionary revision update intentionally marks old Catalog assets stale before saving the dictionary, so a failed second write is conservative rather than falsely current. |
| Evidence / CI URL | Local command output in this Codex task; commits are local and no CI URL is available until pushed |

Current results:

```text
JavaScript: syntax check passed
common:test: BUILD SUCCESSFUL in 14s
test build:  185 tests passed; BUILD SUCCESSFUL in 13s (53 actionable tasks)
GameTest:   all 6 required tests passed; BUILD SUCCESSFUL in 35s
```

New coverage includes the fixed specification golden vector, NFC-equivalent identity collision, revision-sensitive identity, Catalog commit/reload and tamper rejection, manual-status separation, Catalog-aware orphan protection, pronunciation reload and automatic `STALE` transition, same-revision review-only edits, OP/CSRF enforcement, malformed request rejection, Catalog approval and bounded authenticated Ogg preview.

## Dynamic Speech Milestone 1 — 2026-08-04

This is the canonical Milestone 1 result for the neutral Runtime Speech API, addon adapter, immutable registration seam and deadline/cancellation behavior.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech / Manual Provider Milestone 1 — Neutral Runtime Speech API |
| Commit | `cc642d0` (`Add runtime speech preparation API`); includes the completed Milestone 0 documentation |
| Date | 2026-08-04 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Gradle 8.8; Eclipse Temurin 17.0.20 selected explicitly through `JAVA_HOME` |
| Commands | `./gradlew test --no-daemon`; `./gradlew build --no-daemon`; `./gradlew :forge:runGameTestServer --no-daemon`; `lychee docs/*.md`; `git diff --check` |
| Passed | 169 ordinary Gradle tests; all six required Forge GameTests; all six modules built; Markdown links and whitespace checks passed |
| Failed | 0 final verification commands |
| Skipped | External-addon invocation, live server stop/cancellation and prepared asset playback; these remain manual/runtime checks |
| Manual checks | User executed the OP commands with `voicevox/1` on 2026-08-04. Availability returned immediate subtitle readiness with non-blocking `PROVIDER_STATE_UNKNOWN`; prepare then completed via `LIVE_DYNAMIC_SYNTHESIS`, met its deadline, transcoded WAV to Ogg and registered full-hash asset `0faeb1d0c69aaeeeb0ade34bf9606c91a856c379de106c4d2b517c9450467c1f`. Also inspected service lifecycle, main-thread boundary, `TTSBridge` v1 compatibility and bounded queue. |
| Known limitations | File-backed named voice profiles, Catalog approval/STALE state, Catalog-aware GC, prepared full/phrase/segment resolution and direct Speaker consumption of `abs-speech:` assets are later milestones. Transfer and client decode-start estimates use conservative defaults. The running Codex process still resolved bare `java` to Temurin 8 after the user's Scoop change, so verification explicitly selected Temurin 17. |
| Evidence / CI URL | Local command output in this Codex task; committed locally as `cc642d0`, not pushed |

Final results:

```text
test/build: 169 tests passed; final combined rerun BUILD SUCCESSFUL in 22s (53 actionable tasks)
GameTest:  All 6 required tests passed; BUILD SUCCESSFUL in 38s
```

New automated coverage includes:

- display/spoken NFC normalization and result invariants;
- all cache read/write policy semantics at the contract and bridge layers;
- service registry replacement protection;
- immutable SHA-256 asset registration and resolution;
- cached, live, deadline-risk subtitle and unavailable resolution;
- continue-after-deadline and `metDeadline` behavior;
- synchronous availability snapshots without Provider network probes;
- emergency-before-background queue ordering and capacity rejection;
- cancellation of owned work;
- persisted per-stage exponential moving averages.

Manual Runtime evidence reported by the user:

```text
availability: READY / SUBTITLE_ONLY / PROVIDER_STATE_UNKNOWN
prepare: LIVE_DYNAMIC_SYNTHESIS / metDeadline=true
transcode: 113708-byte WAV -> 17199-byte Ogg
asset: abs-speech:sha256:0faeb1d0c69aaeeeb0ade34bf9606c91a856c379de106c4d2b517c9450467c1f
```

This confirms the real Provider-to-transcode-to-immutable-registration path. `PROVIDER_STATE_UNKNOWN` is expected before the first Provider observation because availability checks do not perform blocking network probes.

After this report, Runtime command request IDs were changed to cyan underlined chat components using Minecraft's `COPY_TO_CLIPBOARD` action. Java 17 `test build` still passed all 179 tests in 10 seconds, and the user confirmed the click-to-copy behavior in Minecraft.

## Dynamic Speech Milestone 0 — 2026-08-04

This is the canonical Milestone 0 result. The milestone changed documentation only; the automated commands establish that the audited compatibility baseline still passes before Runtime Speech implementation begins.

| Field | Result |
|---|---|
| Milestone | Dynamic Speech / Manual Provider Milestone 0 — service-boundary audit and design |
| Commit | Working tree based on `d682b05`; stable comparison baseline `90ddd5d` |
| Date | 2026-08-04 (Asia/Tokyo) |
| Environment | Windows 11 amd64; Minecraft 1.20.1; Forge 47.4.10; Gradle 8.8; Eclipse Temurin 17.0.20 selected through `JAVA_HOME` |
| Commands | `./gradlew test --no-daemon`; `./gradlew build --no-daemon`; `./gradlew :forge:runGameTestServer --no-daemon`; `lychee docs/*.md` |
| Passed | 4 commands; 151 ordinary Gradle tests; all six required Forge GameTests; all six modules built; Markdown link scan reported zero errors |
| Failed | 0 final verification commands |
| Skipped | Browser/manual Provider synthesis, production-pack round trip and Dynamic Speech runtime checks; no corresponding feature code exists in Milestone 0 |
| Manual checks | Code-path inspection of WebUI synthesis, Provider, FFmpeg, registration, caches, playback, lifecycle and persistence boundaries |
| Known limitations | System PATH initially selected Temurin 8; the first Gradle configuration attempt failed because Loom dependencies require Java 17. Final commands explicitly selected the installed Temurin 17 toolchain. Architectury Loom 1.7.435 also emits its existing outdated/deprecation warning. |
| Evidence / CI URL | Local command output in this Codex task; no new CI run or URL because the documentation working tree has not been committed or pushed |

Final results:

```text
test:      151 tests passed; BUILD SUCCESSFUL in 25s (18 actionable tasks)
build:     BUILD SUCCESSFUL in 24s (53 actionable tasks)
GameTest:  All 6 required tests passed; BUILD SUCCESSFUL in 50s
lychee:    0 errors
```

The unsuccessful environment preflight is retained as setup evidence rather than counted as a product-test failure:

```text
PATH java: Temurin 8 (1.8.0_502)
Gradle configuration: rejected because datafixerupper requires JVM 17+
Resolution: set JAVA_HOME to C:\Users\user\scoop\apps\temurin17-jdk\current
```

## Audit run — 2026-07-13

Command:

```text
./gradlew build
```

Result: `BUILD SUCCESSFUL in 41s`, 49 actionable tasks executed.

Observed warnings:

- Architectury Loom 1.7.435 is outdated.
- Deprecated Gradle features will be incompatible with Gradle 9.
- Forge entrypoints use a removal-marked `FMLJavaModLoadingContext.get()` API.
- Some common sources use deprecated or unchecked APIs.

Test result: all six module test tasks reported `NO-SOURCE`. The build therefore verified compilation, transformation, remapping and packaging, but did not exercise application behavior.

## Regression run — 2026-07-13

Command:

```text
./gradlew test
```

Result: `BUILD SUCCESSFUL in 7s` after correcting one initially mistyped legacy-key expectation in the new test.

- `common`: 7 bounds/curve/endpoint tests passed.
- `tts-addon`: 6 bridge/cache-key tests passed.
- Loader modules: `NO-SOURCE` (no loader-specific tests yet).
- Total tests: 13.

Covered behavior:

- Fake provider request forwarding through the existing `AddonTTSBridge`.
- Provider metadata exposure and unknown-engine rejection.
- Full synthesis cache key determinism independent of parameter map order.
- Engine, speaker, text and tuning parameters all affect the full cache key.
- Existing legacy command-cache key remains unchanged.
- All four bounds shapes and all four current attenuation curves.
- Dedicated-server hostname, IPv6 and integrated-server audio endpoint generation.

Milestone 2 test run:

```text
./gradlew test
BUILD SUCCESSFUL in 12s

./gradlew :common:test
BUILD SUCCESSFUL in 9s
```

The second run includes the three endpoint tests added after the full test run.

Final verification after all lifecycle/timeout changes:

```text
./gradlew build
BUILD SUCCESSFUL in 1m 10s
53 actionable tasks: 17 executed, 36 up-to-date
```

Final verification after the test and cache-key changes:

```text
./gradlew build
BUILD SUCCESSFUL in 27s
53 actionable tasks: 18 executed, 35 up-to-date
```

Environment:

- Host: macOS
- Initial audit Java: Temurin 25.0.3
- Release-gate Java: Microsoft OpenJDK 17.0.19
- Java release configured by Gradle: 17
- Java 17 runtime build: passed on 2026-07-13

## Automated test layers

### Unit tests (ordinary Gradle test)

- Bridge/provider request forwarding with a fake provider
- Provider parameter schema
- Cache-key determinism and parameter ordering
- Bounds geometry and attenuation functions
- Token single-use and expiry
- Input validation and error mapping where Minecraft classes are not required
- Temporary/atomic file behavior

### Minecraft integration tests

- Packet encode/decode and authorization on the server thread
- Block entity persistence and TOML/NBT precedence
- Dynamic sound registration and cleanup
- Controller queue/retrigger behavior

These tests may require a dedicated test source set or GameTest and must not make ordinary unit tests require a game launch.

### Manual acceptance tests

- WebUI login, configuration and library CRUD
- TTS synthesis, edit/re-synthesis, registration and preview
- Speaker/controller assignment and playback
- Server restart and cache reuse
- Provider stopped, connection refused, timeout and invalid response
- Single player, dedicated server, multiple clients and remote clients
- Client disconnect and server shutdown during download/synthesis
- Missing/hung/failing ffmpeg

## Not yet executed

- Minecraft client launch
- Forge dedicated-server launch
- Fabric runtime launch
- VOICEVOX/compatible provider call
- ffmpeg integration test
- Remote client Minecraft audio transfer
- Sound Physics Remastered compatibility

## Transcoder consolidation

The TTS-side `FfmpegTranscoder` is now a compatibility adapter over the Core generic transcoder. Compilation and the full multi-module build verify the dependency and packaged class linkage; an actual ffmpeg upload/TTS conversion remains a manual integration test.

```text
./gradlew test
BUILD SUCCESSFUL in 20s

./gradlew build
BUILD SUCCESSFUL in 1m 7s
53 actionable tasks: 22 executed, 31 up-to-date
```

The Forge and Fabric addon metadata both declare `abs` as a required dependency. The packaged TTS addon retains its adapter class and resolves the generic transcoder from the required Core mod at runtime.

Manual result: the user confirmed successful operation after the Core/TTS transcoder consolidation on 2026-07-13. Exact loader, server topology and failure scenarios were not recorded, so those broader acceptance cases remain open.

## Input and authorization hardening

```text
./gradlew test
BUILD SUCCESSFUL in 13s
```

19 tests now pass: 12 in `common` and 7 in `tts-addon`. New coverage verifies declared and chunked body limits, mutation-header policy, and rejection of unknown, non-finite and out-of-range provider parameters. Minecraft-side owner/OP/distance packet checks and the two-request synthesis semaphore still require integration or manual tests.

```text
./gradlew build
BUILD SUCCESSFUL in 43s
53 actionable tasks: 26 executed, 27 up-to-date
```

Behavioral limits added in this phase:

- JSON request body: 64 KiB
- Audio upload: 64 MiB, enforced while reading
- TTS text: 10,000 characters
- Concurrent create/re-synthesis operations: 2 per running HTTP handler, excess returns HTTP 429
- Controller configuration: at most 256 targets, 15 queues and 256 entries per queue

## Cache and registration integrity

```text
./gradlew test
BUILD SUCCESSFUL in 6s
```

22 tests now pass: 15 in `common` and 7 in `tts-addon`. New tests cover atomic replacement without leftover temporary files, Ogg magic rejection and deterministic content hashing. Library-level interrupted-write and duplicate-registration tests still require a controllable cache-root seam or Minecraft integration fixture.

```text
./gradlew build
BUILD SUCCESSFUL in 39s
53 actionable tasks: 22 executed, 31 up-to-date
```

New registrations store a SHA-256 content hash and use hash-suffixed Ogg filenames. Source, Ogg and JSON writes use `AtomicFiles`; metadata is committed last. Existing UUID-only cache filenames and metadata without `contentHash` remain readable.

## Client content cache

```text
./gradlew test
BUILD SUCCESSFUL in 16s
```

25 tests now pass: 18 in `common` and 7 in `tts-addon`. Client-cache tests cover verified store/reload, corrupted-file deletion and least-recently-accessed eviction. The production maximum is 128 MiB and individual audio files remain limited to 64 MiB.

```text
./gradlew build
BUILD SUCCESSFUL in 28s
53 actionable tasks: 13 executed, 40 up-to-date
```

Manual tests still required:

- Confirm the second playback of a new hash performs no Minecraft audio transfer.
- Start the same hash on multiple speakers concurrently and verify one download and independent playback.
- Fill beyond 128 MiB with real Ogg files and inspect oldest-access eviction.
- Verify behavior when the server deletes an entry that remains in the client LRU.
- Confirm legacy hashless entries continue to play through the fallback path.

## Server cache maintenance

```text
./gradlew test
BUILD SUCCESSFUL in 17s
```

27 tests now pass: 20 in `common` and 7 in `tts-addon`. New coverage verifies rejection of cache paths outside (or below) the root cache directory, root-level orphan deletion, protection of referenced/recent files, and preservation of TTS cache subdirectories.

Runtime verification is still required for maintenance shutdown and orphan cleanup while WebUI uploads or TTS re-synthesis are active.

## Pre-synthesis TTS cache

```text
./gradlew :tts-addon:test
BUILD SUCCESSFUL in 18s

./gradlew build
BUILD SUCCESSFUL in 1m 3s
```

30 tests now pass across the project: 21 in `common` and 9 in `tts-addon`. New coverage verifies validated full-request cache persistence, corrupt-entry deletion, reuse of a cached result without a second Provider invocation, and request-based duplicate identity independent of generated Ogg bytes.

Manual verification is still required with a real Provider to confirm that repeated WebUI requests skip both the Provider HTTP call and FFmpeg process.

## Deterministic Ogg output

Two independently generated Ogg files for the same VOICEVOX request had different whole-file hashes but identical size, stream properties, duration and decoded PCM SHA-256. Byte differences were limited to Ogg stream serial fields and their page CRCs. Re-encoding twice with `-fflags +bitexact` produced byte-identical Ogg files. A command-construction regression test now requires that flag in the shared Core transcoder.

```text
./gradlew test
BUILD SUCCESSFUL in 31s

./gradlew build
BUILD SUCCESSFUL in 54s
```

## Bounded TTS synthesis cache

The TTS pre-synthesis cache now shares the Core oldest-accessed-file eviction utility with the client cache. Its production limit is 128 MiB. The new addon test uses a small temporary capacity and verifies that saving a newer result removes the older entry while retaining the new one.

```text
./gradlew test
BUILD SUCCESSFUL in 21s

./gradlew build
BUILD SUCCESSFUL in 36s
```

## Configurable TTS cache capacity and Java 17 gate

The addon now creates `config/abs-tts.toml`. `cache.maxSizeMiB` defaults to 128, accepts values from 1 through 1,048,576, and falls back to 128 when invalid. The same file persists `ffmpeg.path`. Two configuration tests cover default generation, configured loading and invalid-value normalization.

```text
Java: Microsoft OpenJDK 17.0.19

./gradlew test
BUILD SUCCESSFUL in 3s

./gradlew build
BUILD SUCCESSFUL in 15s
```

Forge development launch verification generated `forge/run/config/abs-tts.toml` and logged `ABS TTS: loaded config ... (cache 128 MiB)`. The prior launch had loaded a stale July 1 addon JAR from Loom's `remapped_mods` cache. Forge now loads addon source sets directly. Fabric Loader 0.19.3 did not recognize the multi-source-set group as a mod, so Fabric uses current named project artifacts as ordinary development runtime dependencies instead. A Fabric launch then recognized `abs_tts 1.0-SNAPSHOT`, generated `fabric/run/config/abs-tts.toml`, and logged the same 128 MiB configuration.

## Bounded Provider responses

VOICEVOX-compatible Provider reads now enforce 4 MiB JSON and 64 MiB WAV limits, and retain at most 16 KiB from an error response. Unit tests cover an exact-limit response, an oversized declared `Content-Length`, and an oversized stream without a usable declared length.

```text
./gradlew :tts-addon:test
BUILD SUCCESSFUL in 3s
```

36 tests now pass across the project: 22 in `common` and 14 in `tts-addon`. A live HTTP fixture test for connection cleanup, non-200 diagnostics and chunked transfer remains open.

## Provider discovery cache

The addon bridge now reuses Provider availability and engine/speaker discovery results for five seconds. A fake-clock regression test verifies that repeated availability-plus-engine queries perform one Provider probe and one speaker-list request, then refresh both after expiry.

```text
./gradlew :tts-addon:test
BUILD SUCCESSFUL in 3s
```

37 tests now pass across the project: 22 in `common` and 15 in `tts-addon`.

## Persistent engine URLs

The generated `config/abs-tts.toml` now includes validated base URLs under `[engines]` for VOICEVOX, COEIROINK, AivisSpeech, Sharevox and LMROID. Tests cover a custom HTTP URL with a base path, trailing-slash normalization, default generation, and fallback from malformed or unsafe URL forms.

```text
./gradlew :tts-addon:test
BUILD SUCCESSFUL in 8s
```

38 tests now pass across the project: 22 in `common` and 16 in `tts-addon`. Runtime verification with a non-default Provider URL remains open.

## Minecraft audio transfer foundation

CC:Tweaked's 1.20.x upload protocol was reviewed as a design reference. ABS uses the same conservative 30 KiB packet scale and the general pattern of transfer identity, declared size, ordered offsets and final digest validation; no CC:Tweaked source was copied into the implementation.

The public `/audio` HTTP route has been removed. A cache miss now redeems its per-player one-time token over a C2S packet, and the server returns bounded Ogg chunks from an owned scheduled executor. Transfers are limited to two globally and paced in eight-chunk batches. Four pure-Java assembler tests cover exact-limit completion plus rejection of oversized, out-of-order, overflowing and length-changing transfers.

```text
./gradlew test
BUILD SUCCESSFUL in 5s

./gradlew build
BUILD SUCCESSFUL in 13s
```

39 tests now pass across the project: 23 in `common` and 16 in `tts-addon`. Actual two-client playback and disconnect-during-transfer remain manual acceptance tests.

## WebUI RPC routing foundation

The existing Me, TTS, Library and Blocks handlers now sit behind one `WebApiRouter`. A bounded Minecraft RPC request can be represented as a `MemoryHttpExchange`, preserving the same request headers, response status, content type, body limits and authorization paths as the temporary HTTP transport. A unit test covers request metadata and captured JSON responses.

```text
./gradlew :common:test
BUILD SUCCESSFUL in 5s

./gradlew build
BUILD SUCCESSFUL in 13s
```

40 tests now pass across the project: 24 in `common` and 16 in `tts-addon`.

## Loopback WebUI and Minecraft Web RPC

`/abs ui` now starts an authenticated client listener on `127.0.0.1` with a dynamic port. The dedicated server contains no HTTP listener implementation. API requests and responses share 64 MiB bounds, 30 KiB chunks, ordered offsets and SHA-256 validation; uploads and preview Ogg responses therefore use the same transport. Server cache initialization was separated into `ServerAudioCache` so removing HTTP does not affect upload, TTS registration, maintenance or playback.

One new pure-Java test verifies Web RPC chunk sizing and digest rejection. Existing assembler, input-limit, authorization and in-memory exchange tests cover the reused lower layers.

```text
./gradlew :common:test
BUILD SUCCESSFUL in 3s
```

41 tests now pass across the project: 25 in `common` and 16 in `tts-addon`. A real `/abs ui` browser session, 64 MiB upload, Ogg preview and two-client authorization test remain required.

## File-backed WebUI uploads

Web RPC request bodies above 64 KiB are assembled sequentially in an OS-managed temporary file with incremental SHA-256 validation. Cleanup covers success, malformed chunks, checksum failure, timeout, player disconnect and server stop. Audio imports then stream into atomic source storage and pass that file directly to FFmpeg, avoiding a full upload-sized Java heap copy.

Two request-assembly tests cover the file-backed path, digest verification, ordering and cleanup. Two atomic-file tests cover bounded stream writes and non-replacement on overflow. 45 tests now pass across the project: 29 in `common` and 16 in `tts-addon`.

```text
./gradlew test
BUILD SUCCESSFUL in 5s

./gradlew build
BUILD SUCCESSFUL in 14s
```

## Provider error classification

Core and the TTS addon now share typed synthesis failures for unavailable engines, timeouts, Provider HTTP errors and malformed responses. WebUI responses map these to 503, 504 or 502 without exposing the Provider response body. A loopback HTTP fixture verifies HTTP status preservation and malformed `audio_query` classification without requiring a real TTS engine or FFmpeg.

```text
./gradlew :tts-addon:test
BUILD SUCCESSFUL in 12s
```

47 tests now pass across the project: 29 in `common` and 18 in `tts-addon`.

Web RPC request dispatch now uses a separate four-thread worker pool, while response pacing and expiry cleanup use a dedicated single-thread scheduler. This prevents slow Provider or FFmpeg calls from consuming the scheduler needed by unrelated RPC transfers. Runtime concurrency and shutdown interruption remain manual acceptance cases.

## Bridge v1 contract and CI

The supported `ttsbridge` types and post-release additive compatibility rules are documented in `tts-bridge-api-v1.md`. A reflection test protects the three synchronous `TTSBridge` v1 method signatures. The project now contains a GitHub Actions workflow that runs `./gradlew build --no-daemon` on Temurin Java 17; its first hosted run remains unverified until the commit is pushed.

```text
./gradlew test
BUILD SUCCESSFUL in 4s

./gradlew build
BUILD SUCCESSFUL in 20s
```

116 tests now pass across the project: 97 in `common` and 19 in `tts-addon`.

## Forge GameTest foundation

Forge has a separate `gameTest` source set, so test classes and SNBT structures are not packaged in the production mod. `:forge:runGameTestServer` starts the Forge 1.20.1 GameTest launch target headlessly on Java 17, runs the enabled `abs` namespace and exits with the test result. The suite verifies Speaker BlockEntity creation, representative Speaker and Audio Controller NBT round trips, and Controller-to-Speaker playback start and timed completion using a controlled minimal Ogg fixture.

Architectury Loom 1.7 requires two scoped launch workarounds: preserving the case-sensitive `gameTestServer` DLI environment and providing a non-duplicated Java module path. These apply only to the GameTest task and should be removed when a future Loom version handles the Forge template correctly.

```text
./gradlew :forge:runGameTestServer
3 required tests passed
BUILD SUCCESSFUL in 20s
```

## Audio Controller signal transitions

Controller input decisions are isolated in `ControllerSignalTransition`, allowing their semantics to be checked without starting Minecraft. The unit tests cover PULSE rising edges, LEVEL strength changes and falling-to-zero stops, signal clamping, and active-playback STOP/RESTART behavior. The BlockEntity still owns the side effects (starting queues and stopping speakers), while its first server tick now samples the actual neighboring redstone signal after the level is attached.

Sequence expansion is similarly isolated in `ControllerQueuePlan`. Tests verify ordered mixing of ordinary and sequence refs, omission of missing sequences, malformed step handling and non-negative post-track delays. Controller playback schedules the following entry after the decoded track duration plus that step delay, matching WebUI sequence preview semantics.

`ControllerQueueTiming` covers the remaining clock decisions without a running world: exact due-tick boundaries, minimum duration handling, deferred LEVEL loop restarts, and the conditions that stop rather than loop an exhausted queue. Speaker packet side effects still require integration coverage with controlled audio fixtures.

## One-time audio transfer authorization

`TokenStoreTest` uses an injected test clock rather than sleeping. It verifies that a token is valid through its exact 60-second boundary and rejected afterward, can be consumed only once even when two threads race, and is revoked by service cleanup. Minecraft packet delivery remains a separate integration concern.

`AudioTransferServiceLifecycleTest` verifies that transfer-service start and stop are idempotent, that the executor can be started again after shutdown, and that stopping revokes every outstanding transfer token. The test never sends a Minecraft packet.

## Speaker bounds and falloff

`AudioBoundsTest` covers normalized distances for sphere, box, cylinder and hemisphere bounds, including the hemisphere base. It also verifies every falloff curve is monotonic and exactly silent at and outside the configured boundary. This hard cutoff is required because dynamic speaker sounds use `Attenuation.NONE`; without it, the inverse-square curve remained audible everywhere at 10% volume.

## Real-client audio and integration E2E

The manual Wave Writer suites validate real mixed PCM for calibration, spatial bounds, playback control, and cached playback synchronization. The Node test runner covers PCM parsing and negative controls. Run the PCM suites alongside the existing Phase 5 regression when validating changes to playback. [Commands and results](e2e-phase6-verification.md)

The `audio`, `dimension`, and `integration` suites observe ABS playback, Minecraft SoundEngine, and OpenAL. The integration suite calls the production WebUI and TTS adapter through a local fixed-response HTTP server. [Commands and evidence](e2e-phase5ef-verification.md)

## Web session lifetime

`WebSessionStoreTest` uses an injected clock to verify the exact eight-hour validity boundary and rejection immediately afterward. It also covers per-session invalidation, server-wide clearing, unknown tokens and null input without waiting or launching Minecraft.

`WebRpcServiceMetadataTest` fixes the request envelope accepted before chunk assembly: only GET/POST/PATCH/DELETE, local `/api` paths without `.` or `..` segments, bodies from zero through 64 MiB, and exactly 32-byte SHA-256 digests. Absolute, malformed and encoded traversal paths are rejected before routing.

## Block configuration persistence authority

BlockEntity NBT is the sole automatic restore source for Speakers and Audio Controllers. TOML files written on placement or configuration save are operator-readable snapshots and are never loaded implicitly during chunk attachment. This prevents nondeterministic NBT/TOML precedence; representative NBT round trips remain covered by Forge GameTest.

## Sequence metadata persistence

`LibrarySequenceTest` exercises create, load, update, sorted listing and delete against a temporary library root. Folder and sequence IDs are validated inside `LibrarySequence` itself, so crafted Controller refs cannot use `.`/`..` or slash-containing IDs to read JSON outside the library tree.

`LibraryMetadataSafetyTest` verifies malformed folder, audio, TTS and sequence JSON is treated as an unavailable entry rather than escaping into an API or playback exception. Direct folder saves reject null or path-unsafe IDs, and Audio/TTS entry points also reject use before the library root is initialized.

## Library sharing authorization

See [static Library acceptance](static-library-acceptance.md) for current coverage. The B2 through M records below describe individual historical commits, including their temporary rollout restrictions.

## Subtitle overlay state

`SubtitleOverlayManagerTest` verifies trimming and null normalization, the 20-tick minimum lifetime, final-third alpha fade, source-specific stop behavior, replacement by newer playback and invisibility when both text fields are blank. Minecraft HUD drawing remains a client integration concern.

## Static Library B2 review

2026-12-13, Windows, Temurin 17.0.21, Node.js 24.11.1. Local uncommitted A/B1/B2 changes on main `e303c3f`. [Static Library scope and staging limits](static-audio-authorization.md).

- `./gradlew test build :forge:runGameTestServer --rerun-tasks` succeeded. All 74 tasks executed. JUnit XML recorded 288 tests (authorization-api 3, authorization-core 7, common 241, tts-addon 37), with zero failures, errors or skips. All six required Forge GameTests passed with versioned audio fixtures.
- `ABSLibraryAccessTest` checks all 64 masks, independent and combined operations, precedence, overlapping memberships, roles, departure, missing organization data and archive behavior. `LibraryFolderMetadataTest` covers all masks on disk, child copies, stale revisions, missing and malformed fields, version rejection, non-destructive legacy refusal, cache retention and the publication barrier. Existing authorization compatibility, organization and transfer suites ran unchanged.
- `node --test e2e/tests/*.test.mjs` passed all 60 runner tests. Changed JavaScript files passed `node --check`. These are not real-client results. Phase 5 and PCM suites are deferred until normal Library access is authorized and wired. No release acceptance is claimed.

## Static Library playback I/O and organization retirement

Local review on Windows with Temurin 17, Gradle 8.8 and Node 24.11.1, based on `5eedc09`. This historical run used isolated servers before general availability.

- `gradlew.bat --offline test build :forge:runGameTestServer --rerun-tasks --no-parallel` executed all 74 tasks successfully. All 355 Java tests passed (authorization-api 3, authorization-core 7, common 308, tts-addon 37). Both loaders built. All eight named Forge GameTests passed. The Node verifier accepted the Gradle log, and all 61 runner tests passed.
- Forge audio passed 13/13 with two clients. JFR recorded 11 playback starts (44 bytes), 13 other header checks (52 bytes) and five worker reads (272,554 bytes). Worker totals matched cold playback (188,038), warm playback (0), one corrupt client cache (84,516) and late join (0). The scenario also covered Controller ordering, loop, stop, ownership transfer denial and explicit reauthorization.
- Forge dimension passed 3/3 with two clients, including normal arrival and return, then loss of Others READ for a Public source. After both another dimension transition and a reconnect, an already cached listener had no audio, subtitle or transfer for 40 server ticks while the interval was still active.
- Forge GameTest sends the same 8 MiB padded Vorbis fixture to two Speakers from one Controller. A JDK 17 FileRead recording at zero threshold showed two 4-byte header reads in startTrack, 8 bytes total. Fixture construction was outside startTrack. Before this change the code read both full bodies, 16 MiB in this case. This is a byte count, not an elapsed-time or peak-heap measurement.
- The first packet callback runs synchronously with both authorization locks held. GameTest presents a previously eligible request after revocation, stop and retrigger, and with an incorrect path, hash or session. The unit test retains size, modification time and magic while changing content to exercise worker rejection. The tests do not inject network latency at the socket.
- The organization tests hold a link transaction at the decision boundary while a second thread requests retirement. They also check Archive before commit, pending link and unlink across reopen, an associated folder, invalid metadata, a missing manifest and the veto from other domains after detach.
- An initial Windows JFR analysis failed on extended paths after gameplay succeeded. The reader now classifies paths without opening them. A parallel full build and E2E preparation produced missing classes. Run these Gradle builds serially. The TTS duplicate test fixture now includes a readable duration.

## Static Library E/F review

2026-12-13, Windows 11 amd64, Temurin 17.0.21 and Gradle 8.8. The [D3 push build](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/49014311727) passed its java-17 job at 070948f. Local E/F verification used `gradlew.bat test build :forge:runGameTestServer --rerun-tasks`. All 350 Java tests passed (authorization-api 3, authorization-core 7, common 303, tts-addon 37), both loader builds succeeded and all eight required Forge GameTests passed.

- Library cases exercise separate setter and execution rights, OP non-delegation, all three block owners, organization mismatch, missing directory, archive, departure, revocation, queued references, invalid steps, stale views, pending and completed ownership transfer, SYSTEM audit, cache presence and static TTS resynthesis.
- The Forge fixtures create versioned private folders with independent IDs. Only the isolated test source sets the rollout flag. An initial helper in the common package caused a Forge split-package launch failure. The final tests keep fixture setup in the Forge test class and use the default test world, leaving old data intact. No GameTestServer branch remains in product code.
- GameTests exercise the shared save callback and server delivery boundary. Rejection preserves speaker NBT, TOML bytes and the current playback ID. Tests check a pinned interval across a metadata replacement, delivery denial after revocation, no subsequent LEVEL loop, a Public speaker receiving from a Personal controller and denial of a later sequence step. Existing packet timing, token, readiness, stop and subtitle tests ran in the same build.
- These checks do not establish real-client behavior for the C2S GUI, Web RPC, cache-hit playback, reconnects or dimension changes. Normal Library publication remains disabled. No multiplayer E2E run or performance benchmark was performed.

## Static Library D3 implementation

Windows 11 amd64, Temurin 17.0.21, Gradle 8.8, 2026-12-13. The final rerun of test, build and :forge:runGameTestServer passed 343 Java tests (authorization-api 3, authorization-core 7, common 296, tts-addon 37), both loader builds and all six required Forge GameTests. Node 24.11.1 checked app.js syntax.

The existing local Forge test world contained an unversioned gametest directory without meta.json. Three fixtures failed because automatic root creation correctly refused an incomplete scan. A working-directory override alone did not redirect Loom. A temporary Gradle init script set the Forge gameTestServer runDir and prepareGameTestStructures destination to the same fresh directory under forge/build. This preserved the original world, source fixtures and runtime guard. The clean run passed. The original incomplete world still cannot auto-create those roots.

- Disk tests cover concurrent first use, stale views, independent children, old UUID preservation, unchanged lib: lookup, competing requests, simultaneous duplicate approvals, role loss, archive, unlink and separate OP audit. The authenticated HTTP test uses the existing gated dispatch fixture and rejects forged claims.
- Injected interruptions immediately before the decision, after the decision, after folder replacement and after completion. Reopening actual files and retrying resulted in a single folder revision increment, one decision and one completion. Tests also blocked previous-generation writes before decision and completion, simulated an unsupported atomic move, rejected divergent or missing state and verified a committed association survives subsequent departure.
- Frozen v1 input was checked for prior contents, previous bytes, same-generation backup and no repeated upgrade on restart. Unknown state and folder rollback remain fenced. Tests simulate process restart by reopening stores. They do not exercise OS process termination, power loss, real media failure, manual backup restoration or a real-client D3 WebUI session. Normal Library publication remains disabled.

## Static Library D3 policy review

Windows, 2026-12-13. `gradlew.bat test build :forge:runGameTestServer --rerun-tasks` passed 319 unit tests (authorization-api 3, authorization-core 7, common 272, tts-addon 37) and six required Forge GameTests. The added cases cover the CONFIGURE-only projection, cleanup I/O failure after deregistration, preservation of unsupported data, bilateral approvals, stale requests, lost rights, association and unlink. WRITE-only and RBAC tests ran in the same suite. The HTTP tests use the existing isolated dispatch path. No real-client E2E, durable transfer, recovery or OP audit verification is claimed.

## Static Library C/D1/D2 review

Local changes based on `ed5ef94724ed34997030ee92e92e9fe7097dc454` on `docs/post-phase6-audit`. Windows, Java 17. [Staged permissions and limitations](static-audio-authorization.md).

- `./gradlew test build :forge:runGameTestServer --rerun-tasks` passed. All 74 tasks executed. JUnit XML reported 311 tests (authorization-api 3, authorization-core 7, common 264, tts-addon 37), no failures, errors or skipped tests. All six required Forge GameTests passed using the existing isolated server fixture path.
- `LibraryPublicationTest` (15) includes deterministic removal, archive, revocation, deletion and stale-revision interleavings in each of the converter and Provider callbacks. It checks unpublished media cleanup, publication under the same monitors as both writers, a concurrent membership change, broken parent chains, and stale or unauthorized deletion plans. The callbacks are test doubles.
- `LibraryApiAuthorizationTest` (8) exercises the authenticated dispatcher using MemoryHttpExchange and the existing session and CSRF checks. It verifies the outer 503 gate separately, hidden parents and direct IDs, previews, independent permissions, duplicate TTS redaction, Sequence targets, permission confirmations, empty leaf deletion and session invalidation. It does not open the server for clients.
- `node --check common/src/main/resources/webui/app.js` passed with Node 24.11.1. Browser interactions and real-client E2E remain unverified while the publication barrier is active. There is no claim of multi-directory crash recovery or of D3/E/F/M acceptance.
