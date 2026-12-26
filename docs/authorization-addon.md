# ABS standard editing mode and ABS Permissions

Status: Implemented (2026-12-23), build-tested on the current working tree. Runtime/distribution evidence is recorded in [authorization-addon-verification.md](authorization-addon-verification.md). The older [organization and authorization](organization-and-authorization.md), [static audio authorization](static-audio-authorization.md), [Dynamic Speech](dynamic-speech-gh.md) and [runtime API](runtime-speech-api-v1.md) documents describe the detailed model now selected when the optional Permissions addon is installed.

## Modes

| Mode | How selected | Ordinary editing | Detailed management |
|---|---|---|---|
| Standard | No registered `abs_permissions` provider | `DefaultSpeechAuthorizationService` standard policy | Organization/member/grant/ACL/transfer/review operations unavailable (HTTP 501 feature diagnostic; commands report the reason) |
| Detailed | `abs_permissions` provider initialized | `permissions-addon` detailed policy | Existing organization, role, grant, ACL, transfer and review workflow |
| Provider failure | Registered provider throws during capability/decision/Library evaluation | Fail closed with diagnostics; standard allow is never used as fallback | Fail closed |

`serverconfig/abs-authorization.toml` remains the server-authoritative config loaded at world start:

```toml
[editing]
allow_edit_others = true
```

`true` is the default. Existing `[ownership] public_requires_op` and `default_placement_owner` values remain intact. Missing/invalid editing values fall back to `true`.

## Standard mode matrix

| Operation | `allow_edit_others = true` | `false` |
|---|---|---|
| View, preview, play, use existing static audio/TTS/Sequence/Dynamic Speech | Authenticated players | Authenticated players |
| New registration and normal block placement | Allowed; new normal ownership is the placer | Allowed; new normal ownership is the placer |
| Edit/delete own recorded resource or own block | Allowed | Allowed |
| Edit/delete another player's resource or block | Allowed | Denied |
| Edit/delete resource with unknown player owner, Organization/Public-owned world object | Allowed (subject to `public_requires_op`) | Denied for general players, OP manages |
| Ownership transfer | Selected feature unavailable for non-OP; OP remains trusted | Same |
| Organization/member/grant/Library ACL/review management | Feature unavailable | Feature unavailable |
| OP authority | Allowed | Allowed |

Viewing/listening/playback is not owner-limited in either setting. Existing input, distance, identity, hash, type, path, coordinate, netty/CSRF/session and OP checks are not removed. Existing Minecraft/claim-protection behavior is not bypassed. Persisted detailed grants are retained in the snapshot but are not evaluated by the standard policy (including for non-player actors); the Permissions addon evaluates them only when active. OP remains unrestricted in both settings.

Static Library keeps the folder ownership model (`LibraryFolder.ownerUuid`). Partial co-registration/individual registrant ambiguity is resolved by not rewriting existing `ownerUuid`, `organizationId` or `permissionBits`; every filename/entry remains in its folder and is not automatically transferred to another player. `BlockLibrary` playback uses the standard Library policy in standard mode.

World objects retain immutable `WorldObjectId`, `WorldObjectOwner`, ownership revision and NBT. Owner/registrant is recorded only from the trusted server player/context, never from display names or the last editor. Existing Dynamic Speech registrant provenance is recovered only from explicit creation/registration events (`catalog.register` with the registration marker per key and `pronunciation.edit` with the registration marker per semantic id/locale); a later edit of an ownerless asset never becomes registration ownership. Records without a reliable player registration event remain unknown rather than receiving a fabricated owner, and editing never replaces the original registrant.

## Dynamic Speech in standard mode

- Valid new Catalog registrations become `SpeechAssetStatus.AVAILABLE`; valid new pronunciation entries become `ReviewStatus.APPROVED` after validation and atomic save. Client-supplied review status is not trusted.
- `AVAILABLE` and `APPROVED` Catalog entries are usable for authenticated listing/detail/preview in standard mode (and for anonymous Public speech view/resolve). Existing `NEEDS_REVIEW`, `REJECTED`, `STALE` and `INVALID` entries remain unseen and unpreviewable to general players. When the Permissions addon is active, detailed mode retains its existing approved-only visibility/preview contract, so `AVAILABLE` remains hidden from general readers until approved.
- Existing Catalog/pronunciation states, `STALE`, `REJECTED`, `NEEDS_REVIEW`, `UNREVIEWED`, `INVALID` etc. are preserved and never silently approved or made playable merely because the addon is absent.
- Editing an existing owned asset preserves its existing review status; an unapproved existing entry is not auto-approved by absence of the addon.
- Submission and review transitions, legacy recovery and review provenance management are provided only by `abs_permissions` (`PermissionsReviewOperations`). Without it they fail with `REVIEW_WORKFLOW_UNAVAILABLE`.
- Catalog, dictionary, scope IDs, hashes, revisions, generation and stale invalidation remain in ABS common and still share the single atomic management snapshot.

## Permissions addon behavior

`permissions-addon` (`mod id abs_permissions`) implements `SpeechAuthorizationProvider` and registers itself through `SpeechAuthorizationServiceRegistry.registerProvider` in its loader entrypoint. Only one provider is allowed. On server start it creates a fresh `PermissionsAuthorizationService` backed by `authorization-core`, an addon-owned `ManagementStateAuthorizationAdapter`, organization/grant/transfer services, `DetailedLibraryPolicy` and `PermissionsReviewOperations`. Its session is closed and discarded on server stop; a restart creates a new issuer, making old handles foreign.

All detailed decisions use `authorization-core`'s `StandardAuthorizationService`/`StandardOrganizationService` and the existing unified `ManagementState` store. Existing role/grant/ACL tests were moved to `permissions-addon` (not deleted). The standard `allow_edit_others` flag is never consulted by the addon policy and cannot override an addon denial.

## Preservation and diagnostics

- No v1/v2 `ManagementStateStore` schema bump, DTO field rename, enum spelling change, `abs_speech/management-state.json` path change, block NBT change, Scoped Semantic ID change or asset hash change was made.
- Organization IDs, scopes, lifecycle/tombstones, memberships, grants, ACL bits, ownership history, review statuses and provenance remain in the same snapshot when the addon is absent. Standard-mode updates preserve all untouched fields. Unknown JSON fields are carried through snapshot and Library metadata rewrites using schema-aware key sets, while known fields intentionally removed by an update (for example `reviewProvenance` or individual `providerOverrides` entries) stay removed rather than being restored from the previous JSON.
- `GET /api/me` returns server-computed `authorizationMode`, `detailedAuthorization`, `organizationManagement`, `publicGrants`, `ownershipTransfer`, `libraryAcl`, `reviewWorkflow`, `allowEditOthers`, `providerId` and failure diagnostics when present.
- Existing commands and Web endpoints remain addressable for compatibility, but optional detailed operations return a distinct `AuthorizationFeatureUnavailableException` diagnostic (HTTP 501, or 503 for provider failure) rather than an ordinary 403 denial or silently pretending to be absent.
- Provider initialization failure logs the cause and installs a denying service/management/Library policy. Decision exceptions are caught by the guarded service and fail closed; all attempted operations on a failed provider are denied safely.
- Standard UI hides Organization management, Library ACL/change controls and review-only actions from the server capability response while keeping Library, Catalog, pronunciation, Sequence, Speaker and Bounds screens usable.
