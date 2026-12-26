# Authorization addon separation verification

Date: 2026-12-23. Working tree based on `1ac23593b918a1bf7be90961de26887ed2cfa392` plus implementation changes (not a clean checkout of that commit). Java 17: Temurin 17.0.21.1 (Gradle 8.8); Node.js 24.11.1; Windows 11 amd64.

## Commands and outcomes

| Command | Outcome |
|---|---|
| `./gradlew :authorization-api:compileJava :authorization-api:test :authorization-api:verifyIsolation :authorization-core:compileJava :authorization-core:test :authorization-core:verifyIsolation` | Passed (isolation checks passed; api 3 tests, core 11 tests) |
| `./gradlew clean test build` | Passed. All artifacts built: `common`, `fabric`, `forge`, `tts-addon`, `tts-addon-fabric`, `tts-addon-forge`, `permissions-addon`, `permissions-addon-fabric`, `permissions-addon-forge` |
| `./gradlew test build` after line-ending normalization | Passed |
| `./gradlew :forge:runGameTestServer` | Passed: 8/8 required GameTests (`All 8 required tests passed`) |
| `node --test e2e/tests/*.test.mjs` | Passed: 61/61 runner/PCM/protocol tests |
| `node e2e/speech-admin-browser.mjs` | Passed: 19/19 real headless-Chrome interaction steps, 0 page exceptions (`out/speech-admin-browser/result.json`) |
| `node e2e/verify.mjs e2eTest --loader forge --suite integration --order ab` | Passed: verification `my01ig6k`, 6/6 assertion groups, 136.0 s |
| `node e2e/verify.mjs e2eTest --loader fabric --suite integration --order ab` | Passed: verification `my01lh33`, 6/6 assertion groups, 121.9 s |
| `node e2e/verify.mjs e2eTest --loader forge --suite all --order ab` | Passed: verification `my01o9zx`, 42/42 assertion groups, 297.0 s (Clean/Persistence) |
| `node e2e/verify.mjs e2eTest --loader fabric --suite all --order ab` | Passed: verification `my01urtm`, 42/42 assertion groups, 252.7 s (Clean/Persistence) |
| `node e2e/verify.mjs smokeTest --loader all` | Passed: verification `my02o3g9` (526.8 s total): `distribution-build`, `smoke-forge` (`my02ojj4-forge`, 222.1 s), `smoke-fabric` (`my02tbib-fabric`, 282.2 s); each loader ran base / TTS / Permissions / TTS+Permissions |
| `git diff --check` | Clean |

### Java test counts (latest result XMLs)

| Module | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| `authorization-api` | 3 | 0 | 0 | 0 |
| `authorization-core` | 11 | 0 | 0 | 0 |
| `common` | 204 | 0 | 0 | 0 |
| `permissions-addon` | 158 | 0 | 0 | 0 |
| `tts-addon` | 37 | 0 | 0 | 0 |
| **Total** | **413** | **0** | **0** | **0** |

`permissions-addon` retains the detailed authorization, organization/member, grant, ownership-transfer, static Library ACL/publication/change, Speech/Catalog/pronunciation workflow, and browser-fixture tests moved from `common` (not deleted), including a regression test that detailed mode keeps `AVAILABLE` Catalog entries hidden/unpreviewable for general readers until approved. New common tests cover standard editing true/false, standard Library policy, new Dynamic Speech immediate usability and preserved existing states, standard Catalog visibility/preview for usable statuses, OP editing with `allow_edit_others=false`, registration-only Dynamic Speech ownership, standard-mode non-player grant disabling, schema-aware unknown-field preservation (without restoring removed known fields), provider initialization/decision failure fail-closed behavior, and `[editing] allow_edit_others` config loading/persistence.

## Artifact inspection

| Artifact | Result |
|---|---|
| `common/build/libs/abs-common-1.0-SNAPSHOT.jar` | Contains `authorization-api` classes; **no** `io/github/liquidcatmofu/authorization/core` classes and no `io/github/liquidcatmofu/abs/permissions` classes |
| `permissions-addon-forge/build/libs/abs-permissions-addon-forge-1.0-SNAPSHOT.jar` | Contains addon classes and `authorization-core`; **no** `authorization-api` duplicate; no NightConfig bundle |
| `permissions-addon-fabric/build/libs/abs-permissions-addon-fabric-1.0-SNAPSHOT.jar` | Same checks passed |
| `forge/build/libs/abs-forge-1.0-SNAPSHOT.jar`, `fabric/build/libs/abs-fabric-1.0-SNAPSHOT.jar` | Main ABS artifacts contain no `authorization-core` or Permissions addon classes |
| `tts-addon*` artifacts | Built; no Permissions addon/core duplication |

## GameTest adaptation

The two Forge GameTests that previously called `LibraryAccess.configure` (a detailed addon management operation) now exercise the standard-mode contract: `deniedSaveAndRevokedSpeakerDoNotReplaceActiveInterval` verifies non-owner editing denial under `allow_edit_others=false` and active interval stability; `controllerChecksPublicSpeakerAndRechecksSequence` verifies standard collaborative controller/sequence setup and non-owner denial under `allow_edit_others=false`. The detailed ACL revocation/publication behavior remains covered by the moved `permissions-addon` tests.

## Real-client and distribution E2E

- Existing detailed real-client suites execute with the optional `abs_permissions` provider loaded by `e2e/gradle/prepare.init.gradle` (Forge: module source sets; Fabric: named dev artifacts). Normal development launches and Forge GameTests remain on the standard ABS session.
- `e2e/smoke.mjs` now exercises `base`, `tts`, `permissions`, and `tts-permissions` combinations. Each case checks loaded mod IDs on server/client, absence of organization management in standard mode (`ORGANIZATION_MANAGEMENT_UNAVAILABLE`), and its availability through the loaded Permissions addon provider.
- Intermediate E2E findings: the first Forge integration attempt failed with `unknown organization: speechorg` because the E2E launcher did not load the optional addon; `prepare.init.gradle` was corrected and both loader suites passed. One earlier Forge smoke attempt hit the known transient connection timeout before scenario start; an explicit rerun passed without changing the timeout or adding automatic retries.

## Limits / not run here

- Windows real-client E2E (Forge and Fabric, Clean/Persistence, integration, and distribution smoke) and the headless-Chrome admin fixture passed for this working tree. Linux real-client/CI matrices and standard-mode real-client suites remain unexecuted; standard-mode behavior is covered by common/policy tests and the adapted Forge GameTests.
- Audible playback and manual interactive UI click-through remain manual/unverified beyond the automated browser fixture and real-client RPC/GUI checks.
- Java 17 was supplied by `JAVA_HOME` override (`Temurin 17.0.21.1`); default shell Java 8 cannot configure the project.
