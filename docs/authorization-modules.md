# Authorization modules and the optional Permissions addon

Status: Implemented on Java 17 (2026-12-23). See [the addon specification](authorization-addon.md), [the organization design](organization-and-authorization.md), and [the verification record](authorization-addon-verification.md). Earlier extraction evidence remains recorded in [authorization-extraction-verification.md](authorization-extraction-verification.md) as history.

## Dependency direction and artifacts

```text
permissions-addon -> common (compileOnly) + authorization-api (through common)
                  -> authorization-core (bundled only by the addon)
permissions-addon-fabric / permissions-addon-forge -> permissions-addon
tts-addon -> common -> authorization-api
fabric / forge -> common (bundles authorization-api only)
```

- `authorization-api` remains the pure Java shared API module. Its output is bundled in the ABS common artifact, which is the single runtime owner of `io.github.liquidcatmofu.authorization.api` and the six compatibility names in `io.github.liquidcatmofu.abs.authorization`.
- `authorization-core` remains a pure Java module, but it is no longer a dependency of `common` and is not included in the ABS JAR. It is bundled only in `permissions-addon` and its platform artifacts.
- `permissions-addon` contains the detailed policy, login/role/grant evaluation, organization/member management, Public grant management, ownership-transfer service and review/approval workflow. Its classes live under `io.github.liquidcatmofu.abs.permissions`; the addon does not bundle a second copy of API classes.
- `permissions-addon-forge` and `permissions-addon-fabric` assemble the platform JARs and register the optional provider. No loader metadata, new dependency or resident worker was added to ABS common or to the TTS addon.

## Single connection point

`SpeechAuthorizationServiceRegistry` is the single connection point. At most one `SpeechAuthorizationProvider` is registered; conflicting providers are rejected rather than composed. ABS server startup creates one fresh session per world from the registered provider, or the standard session when no provider is installed. Session close and server stop discard the service, management services, Library policy and handles. A new issuer identity on the next start invalidates old handles.

`SpeechAuthorizationService.evaluate(ManagementStateSnapshot, SpeechAuthorizationRequest)` is the common pure policy entry for both initial checks and commit-time rechecks. `SpeechResourceAuthorization` and the management mutations use this entry; no management operation calls `AuthorizationComposition` directly. `LibraryPolicy` is selected from the same session for evaluation and playback execution.

## Standard ABS mode (no Permissions addon)

`DefaultSpeechAuthorizationService` implements the standard editing policy without `authorization-core`.

- `serverconfig/abs-authorization.toml`:

  ```toml
  [editing]
  allow_edit_others = true
  ```

- Authenticated players can view, listen to and use existing static audio/TTS/sequences/Dynamic Speech in either setting. New registration and placement are allowed; new normal placements are owned by the placing player.
- With `allow_edit_others = true`, authenticated players may edit/delete each other's static audio/TTS/sequences, Speaker/Controller/Bounds and related settings, including Organization/Public-owned objects and resources lacking a proven player owner. Ownership is not changed by editing. Folder ACLs, memberships and grants are preserved but are not additional normal-operation conditions.
- With `allow_edit_others = false`, only the recorded owner (or OP) may edit/delete their resources; all authenticated players keep view/use/playback access. Existing folder ownership (represented by `LibraryFolder.ownerUuid`) is the baseline. Existing ACL bits and organization links are retained unchanged. Unknown-owner resources and Organization/Public-owned objects are OP-managed.
- Owner/registrant values come from the trusted server execution context and persisted history, never from a client body, display name, last editor, or a fabricated value. Existing Dynamic Speech registrants are recovered from append-only `pronunciation.edit` / catalog `catalog.register` audit events; data without a reliable event remains owner-unknown. New player registrations create the audit event atomically with the asset. Existing unapproved/rejected/invalid/STALE states are never auto-approved or swept.
- `WorldObjectAccessPolicy` keeps object IDs, owners, ownership revisions and NBT intact. OP remains unrestricted. Existing `public_requires_op` policy remains authoritative for Public world objects. Ownership transfer and Library ACL/change management are optional-addon features and return a feature-unavailable diagnostic without the addon.
- Dynamic Speech new registration is persisted only after validation and becomes usable in standard mode (Catalog `AVAILABLE`, pronunciation `APPROVED`). Existing Catalog/pronunciation review states are preserved; `submit`, `review`, recovery and other detailed management operations return `REVIEW_WORKFLOW_UNAVAILABLE` without the addon. Review implementation lives in `permissions-addon` (`PermissionsReviewOperations`).

## Permissions addon mode

When `abs_permissions` is installed, its session replaces the standard policy for ordinary and management operations. Detailed editing permissions, role/grant evaluation, Organization lifecycle rules, static Library ACL evaluation (`OP -> Owner -> Organization -> Others`), Public grants, ownership transfers and the review/approval workflow run through the existing unified `ManagementState` transaction and audit log. `allow_edit_others` is not consulted by the addon and cannot override an addon denial. Detailed tests formerly in `common` are retained in `permissions-addon`.

## Failure and diagnostics

- Provider initialization failure logs the failure and installs a failing-closed session. All guarded decisions, handles, management features and Library evaluation deny/serve a diagnostic; standard allow is not used as a fallback.
- Provider decision exceptions during `issue`, `check`, `evaluate`, `checkUnowned` or Library evaluation are logged and safely denied. Capabilities expose `authorizationMode`, `authorizationFailureCode`/`authorizationFailureMessage` and feature flags through `GET /api/me`.
- Unsupported optional features return HTTP 501 with a JSON `code` (or 503 for provider failure), distinct from a 403 permission denial and from 404 not-found. The standard WebUI uses the server capability flags to hide Organization management, Library ACL/change controls and review-only actions while retaining basic Library, Catalog, pronunciation, Sequence, Speaker and Bounds UI.

## State and compatibility

No management-state schema version, JSON DTO field, enum spelling, file name, Scoped Semantic ID, asset hash or NBT format was migrated. Absolute organization identities/scopes are retained in standard mode and are not merged into Public or renamed. In `permissions-addon`, the unified v1/v2 store, atomic snapshot replacement, previous-generation retention, existing `ManagementStateStore` loading and identity continuity checks remain the storage boundary. `ManagementStateAuthorizationAdapter` is addon-owned; common retains the DTOs, codecs, transaction host and read-only compatibility directory/transfer history needed for loading and recovery.

Unknown JSON fields in the management snapshot and static Library metadata entries are preserved when ABS rewrites known fields. Folder metadata now accepts unknown fields while rejecting missing/duplicate/invalid known fields; unknown fields are carried forward on save/change completion. Library entry updates preserve unknown fields. This does not change known-field validation.

## Compatibility facades and remaining coupling

`OrganizationManagementService`, `OwnershipTransferService`, `PublicGrantManagementService` and `FolderAccess` retain their historical fully-qualified names in `common` as compatibility facades/value helpers. The first three forward management operations to the registered session or feature diagnostic; ownership-transfer limits remain constants. `FolderAccess.evaluate/execution` remains a public pure compatibility helper and is used by the addon's `DetailedLibraryPolicy`. `LibraryChanges`/`LibraryOwnershipPolicy` remain common-owned transition/codec helpers because completed and pending Library changes share the management snapshot and startup reconciliation, but their API endpoints and ACL configuration are gated by the server capability contract when the addon is absent. No second authorization state store, role database or global policy registry exists.

Not implemented/out of scope here: LuckPerms/FTB Teams adapters, CC:Tweaked integration, MTR/CRN, Milestone 3, further Minecraft versions, and conversion or physical split of existing unified state.

## Verification entry points

```sh
./gradlew :authorization-api:compileJava :authorization-api:test :authorization-api:verifyIsolation
./gradlew :authorization-core:compileJava :authorization-core:test :authorization-core:verifyIsolation
./gradlew clean test build
./gradlew :forge:runGameTestServer
git diff --check
```

The current run results are recorded in [authorization-addon-verification.md](authorization-addon-verification.md).
