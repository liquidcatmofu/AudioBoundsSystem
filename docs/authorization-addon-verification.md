# Authorization addon separation verification

Date: 2026-12-23. Working tree based on `1ac23593b918a1bf7be90961de26887ed2cfa392` plus implementation changes (not a clean checkout of that commit). Java 17: Temurin 17.0.21 (Gradle 8.8); Windows 11 amd64.

## Commands and outcomes

| Command | Outcome |
|---|---|
| `./gradlew :authorization-api:compileJava :authorization-api:test :authorization-api:verifyIsolation :authorization-core:compileJava :authorization-core:test :authorization-core:verifyIsolation` | Passed (isolation checks passed; api 3 tests, core 11 tests) |
| `./gradlew clean test build` | Passed. All artifacts built: `common`, `fabric`, `forge`, `tts-addon`, `tts-addon-fabric`, `tts-addon-forge`, `permissions-addon`, `permissions-addon-fabric`, `permissions-addon-forge` |
| `./gradlew test build` after line-ending normalization | Passed |
| `./gradlew :forge:runGameTestServer` | Passed: 8/8 required GameTests (`All 8 required tests passed`) |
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

## Limits / not run here

- No dedicated-server/real-client distribution smoke run was performed in this session; the existing `e2e/` scripts were updated (`speechBrowserFixture` now runs from `:permissions-addon`, and addon artifacts were added to the distribution export/evidence lists) but `node e2e/verify.mjs`, `e2e/speech-admin-browser.mjs`, and Fabric/Forge real-client/config-by-config launcher matrices remain unexecuted.
- Forge/Fabric GameTest/JUnit runs validate server-side code and packages; audible playback, two real-player UI/network sessions, provider outage, and live client reconnection remain manual/unverified.
- Java 17 was supplied by `JAVA_HOME` override (`Temurin 17.0.21`); default shell Java 8 cannot configure the project.
