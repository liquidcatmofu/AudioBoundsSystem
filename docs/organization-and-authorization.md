# Organization, Authorization and World-Object Ownership

Status: Normative and accepted after external design review (2026-08-04). This specification is a mandatory Milestone 2.5 gate before Milestone 3.

This document defines the authorization model that must be settled before Dynamic Speech Milestone 3. The original pre-release design allowed replacement of development-only schemas. The extraction checkpoint below preserved v1. The approved [D3 update](static-library-d3-design.md) reads v1 and adds Library decisions to management v2. Further schema or compatibility changes require a separate decision.

## Goals

- support several independent operators or companies on one multiplayer server;
- permit different pronunciations and prepared assets for the same displayed text;
- provide a safe Public scope for reusable speech;
- authorize players, automation, integrations and ABS-owned background work;
- assign every placed Speaker and Audio Controller to an explicit owner;
- allow integrations that do not understand ABS organizations to use a safe public subset;
- retain OP as a server-wide break-glass administrator;
- record who changed ownership or made a review decision.

This is an authorization boundary for ordinary players, Lua programs, WebUI sessions and cooperative integrations. It is not a security sandbox against a malicious Java mod running in the same JVM.

## Current implementation and gaps

At main `e303c3f`, Speaker and Controller ownership uses an immutable object ID, owner and revision. Placement selection, configure, trigger, link, break and two-sided transfer checks exist. First-writer claims and unchecked shift triggering describe the old implementation. Redstone remains environmental. Runtime Speech requires server-issued handles.

The [static Library](static-audio-authorization.md) uses versioned folder permissions for normal listing, management, preview, configuration and playback. The Catalog and pronunciation [management API](dynamic-speech-gh.md) checks the current scope and operation. I makes the administration panel available to authenticated actors and consumes the server-computed scope and entry capabilities from the read-only `/api/speech/access` endpoint and entry responses; scope selection, separated edit/submit/review, conditional history, lazy preview and conflict handling do not duplicate RBAC rules in the client. The static Library has a transfer UI. J adds authenticated organization and member management through the existing organization service, management state and archive confirmations, exposing only visible organizations and server-computed action flags without a management-state revision. Public grant and block transfer administration still lack a WebUI. See the [post-Phase 6 audit](post-phase6-audit.md) for the original implementation boundaries and subsequent decisions. The following sections describe the target unless explicitly marked as implemented.

## Scopes

Speech management resources use exactly two externally selectable scope kinds.

```java
public enum SpeechScopeKind {
    PUBLIC,
    ORGANIZATION
}

public record SpeechScope(
    SpeechScopeKind kind,
    Optional<OrganizationId> organizationId
) {
}
```

`PUBLIC` has no organization ID. `ORGANIZATION` requires one. `SYSTEM` may exist as an internal actor or job owner, but it is not a user-selectable speech-data scope.

Dynamic Speech deliberately has no Personal scope in Milestone 2.5. Membership of a Personal object's owner does not confer Organization Dynamic Speech access. Adding Personal speech would require an explicit contract change.

### Static Audio Library

[ADR-034](architecture-decisions.md) and the [static resource specification](static-audio-authorization.md) govern this separate domain. Each resource has an Owner and may also have an Organization. Select the first matching class in OP → Owner → Organization → Others order. OP and Owner always have full access. The other two classes each configure READ, WRITE and CONFIGURE independently. Role expansion does not apply. S1–S10 are approved. Folder-level permissions copy once at child creation. Unversioned metadata is rejected without migration.

### Public

Public means reusable, not publicly writable.

- approved Public speech may be resolved and played without organization membership;
- Public Catalog metadata may be viewed by authenticated users unless server policy makes it private;
- Public pronunciation, asset, review and job mutations require an explicit Public grant or OP;
- anonymous or legacy integrations may not cause live synthesis, imports, reviews or other mutations;
- a Public-specific manager list is stored separately from organization membership.

The current grant administration surface is intentionally OP-only. OP may issue a time-bounded grant to a Player, Automation or Integration actor, limited to speech, pronunciation, Catalog review, preparation-job or production-pack permissions; world-object, membership and organization-management permissions are never grantable through the Public scope. Grants are audited on creation and revocation, and the command defaults to a 60-minute expiry (1–10080 minutes when specified). A future Public-specific manager list may delegate this operation without changing these limits.

### Organization

Organizations isolate management, pronunciation, preparation, coverage and production workflows.

```java
public record Organization(
    OrganizationId id,
    String displayName,
    OrganizationStatus status
) {
}

public enum OrganizationStatus {
    ACTIVE,
    ARCHIVED,
    TOMBSTONED
}
```

`OrganizationId` is an immutable, path-independent identifier matching `[a-z][a-z0-9_-]{1,31}`. A company rename changes only `displayName`. IDs are never reused.

Organization lifecycle is explicit:

| Operation | Active | Archived | Tombstoned |
|---|---:|---:|---:|
| resolve/play existing approved asset | allowed | allowed | not selected for new resolution |
| play already configured prepared asset by redstone | allowed | allowed | no active object may remain |
| live synthesis | allowed with permission | denied | denied |
| new preparation job | allowed with permission | denied | denied |
| Production Pack import/export | allowed with permission | denied | denied |
| Catalog/pronunciation mutation | allowed with permission | denied | denied |
| ordinary placement/configuration | allowed with permission | denied | denied |
| OP transfer/recovery | allowed | allowed | historical inspection only |

When an Archived organization's configured playback lacks a prepared asset, resolution returns a diagnostic and never starts synthesis. Organizations are never physically deleted. After all active resources and world objects are transferred or retired, OP may tombstone one with an audited reason. Historical provenance, audit events and IDs remain resolvable for inspection.

## Scoped Semantic IDs

The fixed Java field order and canonical byte encoding of `SpeechAssetKey` do not change. Organization identity participates through a centrally generated, globally unique `semanticId` value.

```text
public:<local-semantic-id>
org.<organization-id>:<local-semantic-id>
```

Examples:

```text
public:phrase:next_station
org.company_a:station:central
org.company_b:station:central
```

The last two IDs may share the display text `日本橋` while having different readings, review decisions and prepared assets. Code must use one `ScopedSemanticId` factory/parser; callers must not concatenate prefixes themselves.

A transit-side physical station ID remains separate metadata. Sharing a physical location does not force companies to share a speech identity.

Requirements declare their fallback explicitly:

```java
public enum SpeechScopeFallback {
    SCOPE_ONLY,
    ORGANIZATION_THEN_PUBLIC
}
```

Company-specific readings use `SCOPE_ONLY`. Generic prompts may use `ORGANIZATION_THEN_PUBLIC`. The resolver never guesses that a company-specific station name may fall back to a Public pronunciation.

## Actors

Authorization applies to an actor rather than assuming a player UUID.

```java
public enum SpeechActorType {
    PLAYER,
    AUTOMATION,
    INTEGRATION,
    SYSTEM,
    ANONYMOUS
}

public record SpeechActorRef(
    SpeechActorType type,
    String provider,
    String subjectId
) {
}
```

Examples:

```text
PLAYER      / minecraft     / <player-uuid>
AUTOMATION  / computercraft / <opaque-computer-id>
INTEGRATION / transit_mod   / announcement-controller
SYSTEM      / abs           / preparation-scheduler
ANONYMOUS   / abs           / public
```

Provider-qualified opaque IDs prevent Core from depending on CC:Tweaked, FTB Teams or another optional mod.

## Authorization scopes

The existing scope hierarchy below describes the API and stored compatibility types. `StaticAudioAuthorizationScope` and `StaticAudioOwnership` cannot represent the new independent resource fields. They do not define the new Library decision procedure.

```java
public sealed interface AuthorizationScope
    permits SpeechAuthorizationScope,
            StaticAudioAuthorizationScope,
            OrganizationAuthorizationScope,
            WorldObjectAuthorizationScope,
            GlobalAuthorizationScope {
}

public record SpeechAuthorizationScope(
    SpeechScope speechScope
) implements AuthorizationScope {
}

public record StaticAudioAuthorizationScope(
    StaticAudioOwnership ownership
) implements AuthorizationScope {
}

public record OrganizationAuthorizationScope(
    OrganizationId organizationId
) implements AuthorizationScope {
}

public record WorldObjectAuthorizationScope(
    WorldObjectOwner owner,
    WorldObjectId objectId
) implements AuthorizationScope {
}

public enum GlobalAuthorizationScope implements AuthorizationScope {
    INSTANCE
}
```

`WorldObjectId` is a UUID created with the BlockEntity and persisted in NBT. Dimension and position are mutable location metadata, not object identity. Including both owner and object ID permits per-object grants, transfer revision checks and unambiguous audit after a block position is reused.

## Permissions and roles

Permissions are checked against an actor and resource scope.

```java
boolean hasPermission(
    SpeechAccessHandle access,
    SpeechPermission permission,
    AuthorizationScope scope
);
```

The initial permission set is:

```text
SPEECH_VIEW
SPEECH_RESOLVE_APPROVED
SPEECH_SYNTHESIZE
PRONUNCIATION_EDIT
PRONUNCIATION_REVIEW
CATALOG_REVIEW
PREPARATION_JOB_MANAGE
PRODUCTION_PACK_MANAGE
WORLD_OBJECT_PLACE
WORLD_OBJECT_VIEW
WORLD_OBJECT_CONFIGURE
WORLD_OBJECT_TRIGGER
WORLD_OBJECT_LINK
WORLD_OBJECT_BREAK
WORLD_OBJECT_TRANSFER
MEMBERSHIP_MANAGE
ORGANIZATION_MANAGE
```

Player membership may contain multiple roles.

| Role | Effective permissions |
|---|---|
| Viewer | view approved pronunciation, approved assets and coverage summaries only |
| Editor | Viewer plus pronunciation editing, submission, access to unapproved dictionary editing fields and preparation-job management |
| Reviewer | Viewer plus pending/rejected review candidates, review history and pronunciation/Catalog review; editing is not implied |
| Operator | resolve/synthesize and operate or link organization world objects |
| Builder | place, configure and break organization world objects |
| Manager | all organization permissions including membership and ownership transfer |
| OP | all scopes and permissions, organization creation/archive and emergency recovery |

Servers may grant several roles to one player. Role-to-permission expansion is versioned Core policy; persistence stores roles and exceptional direct grants separately.

Automation receives explicit narrow grants rather than player roles by default. Review and membership permissions are never included in a default automation grant.

## Access handles and public API

Callers must not be trusted merely because they supplied an actor string. A server-side adapter authenticates its execution context and obtains an opaque, short-lived `SpeechAccessHandle`.

Examples:

- Minecraft packet handling creates a player handle from the actual `ServerPlayer`;
- WebUI RPC creates a player handle from the validated Minecraft session;
- the ABS scheduler receives a registered System handle;
- a CC:Tweaked peripheral adapter creates an Automation handle from the actual computer context;
- an integration without an adapter receives only the Anonymous Public handle.

The implemented Runtime interface now requires a handle for all three operations:

```java
public interface RuntimeTtsService {
    CompletableFuture<SpeechResolutionResult> prepare(
        SpeechAccessHandle access,
        SpeechRequest request
    );

    SpeechAvailability checkAvailability(
        SpeechAccessHandle access,
        SpeechRequest request
    );

    void cancel(
        SpeechAccessHandle access,
        SpeechRequestId requestId
    );
}
```

Each active request records its actor and scope. Cancellation requires the submitting actor, an appropriate scope manager, or OP. Anonymous callers may check availability and resolve existing approved Public assets, but may not cause new synthesis.

`SpeechAccessHandle` is opaque, short-lived and never serializable. It must not be stored in BlockEntity NBT, item NBT, organization snapshots, scheduled jobs, preparation jobs, audit details or integration configuration. Persistent records store only authenticated descriptors such as `SpeechActorRef`, owner, configured scope and grant ID.

Every execution obtains a new handle from the server-side Authorization Service. A scheduled job is reauthorized when it starts, so membership removal or organization archival takes effect without waiting for an old handle to expire. Cancellation may use a refreshed handle for the same actor; the request record retains the submitting actor and scope.

World-object execution follows this lifecycle:

```text
redstone or scheduled activation
-> read WorldObjectId, WorldObjectOwner and configured resource scope
-> construct the registered owner-derived Automation descriptor
-> Authorization Service validates current owner/status/grants
-> issue a short-lived SpeechAccessHandle
-> call RuntimeTtsService
-> discard the handle after the operation
```

For an Archived organization, handle issuance permits resolution of an existing approved/prepared asset but denies synthesis and job creation.

## Integrations without organization support

An integration that knows nothing about ABS authorization remains useful through a deliberately limited compatibility gateway.

| Operation | Anonymous integration | Registered automation |
|---|---:|---:|
| resolve approved Public asset | allowed | allowed |
| play resolved Public asset | allowed | allowed |
| resolve organization asset | denied by default | allowed with scope grant |
| live synthesis | denied | allowed with `SPEECH_SYNTHESIZE` |
| submit preparation job | denied | allowed with job permission |
| edit or review | denied | denied by default |
| membership or ownership transfer | denied | denied |

A future CC:Tweaked adapter binds an adapter-supplied opaque computer ID to ABS grants. Lua code never receives or submits a reusable secret token. A manager or OP performs pairing from a trusted Minecraft/WebUI context. If a computer has no stable identity available from its adapter, administrators may grant the entire integration a service identity, but this is broader and must be visibly marked as such.

## World-object ownership

Every placed ABS world object has exactly one owner reference.

```java
public enum WorldObjectOwnerKind {
    PERSONAL,
    ORGANIZATION,
    PUBLIC
}

public record WorldObjectOwner(
    WorldObjectOwnerKind kind,
    Optional<UUID> playerId,
    Optional<OrganizationId> organizationId
) {
}
```

Each BlockEntity also stores an immutable `WorldObjectId` and monotonically increasing ownership revision. The owner constructor enforces exactly one applicable identifier. Ownerless blocks are invalid. OP may recover an invalid development block but ordinary interaction does not implicitly claim it. Access handles are never stored.

### Placement selection

An ABS management item exposes an ownership selector before placement. It lists:

- Personal;
- organizations in which the player has `WORLD_OBJECT_PLACE`;
- Public for every player by default, or only OP when the world config enables OP-only Public ownership;
- all choices for OP.

The selected placement context is stored server-side for the player and mirrored in the management item UI or tooltip for clarity. Any item NBT or client packet is only a requested scope. The server revalidates membership and permission at placement time. With no selection, Personal is the safe default. An invalid or expired organization selection rejects placement and preserves the block item rather than silently assigning another owner.

The command selection is time-bounded. The default is 30 minutes, an explicit duration uses the server's wall clock rather than game ticks, and the confirmation reports the exact expiration time with an offset. The management-item selection remains active until changed or logout. Ordinary use opens the management screen; Sneak-use cycles through currently selectable owners. The screen exposes organization membership and roles for inspection, but authorization remains server-side and the item itself never carries authority.

The current implementation exposes both the session-scoped management item and a 30-minute command context:

```text
/abs ownership place personal
/abs ownership place organization <organization-id>
/abs ownership place public
```

Each command accepts an optional final duration in minutes from 1 through 1440. Successful selection reports the exact wall-clock expiration, and successful ABS block placement reports the owner in the action bar.

The `abs:ownership_management` item opens the server-authored choice list on ordinary use. It includes Personal, organizations visible through membership or an explicit placement grant, and Public. Organizations without `WORLD_OBJECT_PLACE` remain visible for inspection but cannot be selected. Public is selectable by every player in the default open mode and is display-only for non-OP players in OP-only mode. The server validates every selection packet again, retains item selection only for the player's current login session, and clears it on disconnect.

Personal and Organization selection is available to an authorized player. Public world objects use one world-level mode: open to all players by default, or OP-only. The same mode governs placement, configuration, trigger, linking, breaking and transfer so the server never creates a Public object that its placer cannot operate. The explicit selection remains active for repeated placement until changed or expired. If organization status, membership, role or OP status no longer permits it, the placement event is cancelled and the player must select again.

The world-scoped configuration is stored at `serverconfig/abs-authorization.toml` and loaded on server start:

```toml
[ownership]
public_requires_op = false
default_placement_owner = "PERSONAL"
```

`default_placement_owner` accepts `PERSONAL` or `PUBLIC`. When `PUBLIC` is combined with `public_requires_op = true`, OP players default to Public while non-OP players safely default to Personal and a startup warning is logged.

### World-object operations

| Operation | Personal | Organization | Public |
|---|---|---|---|
| view configuration | owner or OP | `WORLD_OBJECT_VIEW` or OP | authenticated viewers by policy |
| configure | owner or OP | `WORLD_OBJECT_CONFIGURE` or OP | every Player in open mode; OP in OP-only mode |
| manual trigger/stop | owner or OP | `WORLD_OBJECT_TRIGGER` or OP | every Player in open mode; OP in OP-only mode |
| link Controller/Speaker | owner or OP on both | `WORLD_OBJECT_LINK` on both scopes | every Player in open mode; OP in OP-only mode |
| break | owner or OP | `WORLD_OBJECT_BREAK` or OP | every Player in open mode; OP in OP-only mode |
| transfer ownership | owner plus target acceptance, or OP | `WORLD_OBJECT_TRANSFER` on source and placement/manage on target | every Player in open mode; OP in OP-only mode |

Removing a player's organization membership immediately removes their management access; it does not change ownership of already placed objects.

Organization archival locks new placement and mutation. Existing objects may play already prepared assets through their configured redstone behavior and may be transferred or removed by OP. Missing audio produces an archived-scope diagnostic without synthesis. Tombstoning is prohibited while owned resources or world objects remain.

### Ownership transfer protocol

Ownership never changes from a one-sided request.

```java
public enum OwnershipTransferStatus {
    PENDING,
    ACCEPTED,
    REJECTED,
    EXPIRED,
    CANCELLED,
    COMPLETED
}

public record OwnershipTransferRequest(
    UUID requestId,
    WorldObjectId objectId,
    long expectedOwnershipRevision,
    WorldObjectOwner source,
    WorldObjectOwner target,
    SpeechActorRef initiatedBy,
    Instant createdAt,
    Instant expiresAt,
    OwnershipTransferStatus status
) {
}
```

The source actor needs transfer permission. A Personal target must be accepted by that player; an Organization target by a Manager or a dedicated target-acceptance permission; a Public target by a Public manager. Acceptance compares `expectedOwnershipRevision` with the current BlockEntity revision to reject stale or replayed requests. Completion increments the revision and writes an audit event.

Block ownership transfer currently uses the command surface; its authenticated WebUI is deferred to L. The executable transfer surface is:

```text
/abs ownership transfer help
/abs ownership transfer list
/abs ownership transfer request personal <player>
/abs ownership transfer request organization <organization-id>
/abs ownership transfer request public
/abs ownership transfer accept <request-id>
/abs ownership transfer reject <request-id> [reason]
/abs ownership transfer cancel <request-id>
/abs ownership transfer override <request-id> <reason>
```

Request uses the Speaker or Controller the player is looking at within eight blocks, so coordinates are not command arguments. Accept and OP override need only the request ID: it is already bound to an immutable object ID, source, target and ownership revision. The server resolves only a loaded BlockEntity with that object ID and asks the operator to load the target chunk if it cannot be found. Request IDs are clickable in chat, available through `transfer list`, and Tab-completed only from active requests visible to that actor. The Transfer screen automatically fills the active request for its own object.

The request record is required for ordinary transfer because the source and target are separate authorization decisions and both decisions must be durable and auditable. It does not need to be managed as a raw UUID in normal GUI use. `override` is an OP-only recovery action for an existing request when target acceptance cannot be obtained; it skips target acceptance, not source/revision validation, and always records a nonblank reason. It is not a normal unilateral transfer shortcut.

Organization bootstrap and membership commands are:

```text
/abs organization create <organization-id> <display-name>
/abs organization archive <organization-id> <reason>
/abs organization member list <organization-id>
/abs organization member set <organization-id> <player> <role>
/abs organization member remove <organization-id> <player> [reason]
/abs organization role list
/abs organization role describe <role>
```

Creation and archive require actual command-source OP authority. Membership listing and changes permit OP or an Organization Manager after the organization has been bootstrapped. ROLE arguments provide command completion; `role describe` reports both a human-readable summary and the exact expanded permissions. Setting a membership currently replaces its complete role set with the one supplied role. Rejection and membership-removal reasons are optional context; organization archive and OP transfer override reasons remain mandatory audit evidence. Authorization failures are reported in chat and the action bar rather than being hidden as unavailable commands.

J exposes the same operations through the authenticated WebUI under `/api/organizations`: visible organization listing/detail with server-computed capability flags, OP-only creation, member listing guarded by `MEMBERSHIP_MANAGE`, full role-set replacement/removal, role permission listing, and OP-only two-step archive using the shared process-local `OrganizationArchiveConfirmations`. Member targets are confirmed online player UUIDs (matching the existing online-player command constraint); member role updates and removals require the viewed role set as `expectedRoles` (missing or malformed values are rejected) and compare it inside the existing `ManagementState` transaction, including already-removed members, so stale screens receive HTTP 409 without overwriting newer roles or adding audit/revision. Web API member removal also revalidates the organization's latest lifecycle inside the transaction and rejects archived organizations, while the existing command path preserves its prior OP recovery authority. Member list authorization and returned memberships use one immutable ManagementState snapshot through the existing authorization service. Direct access to an invisible organization returns 404; authenticated mutations use the current session identity and server-side OP lookup, reject client-supplied authority fields, and reuse the Web RPC authentication/CSRF path. No REST-specific authorization or storage model is introduced.

Public grant commands are:

```text
/abs authorization public grant player <player> <permissions> [minutes]
/abs authorization public grant automation <provider> <subject> <permissions> [minutes]
/abs authorization public grant integration <provider> <subject> <permissions> [minutes]
/abs authorization public list
/abs authorization public revoke <grant-id> [reason]
```

`<permissions>` is a comma-separated list. Only `SPEECH_*`, pronunciation edit/review, Catalog review, preparation-job and production-pack permissions are accepted. Grant creation and revocation require OP; failed attempts are reported rather than hidden by command-tree predicates.

Archive is a confirmed destructive operation. The first command performs no mutation and returns a red confirmation action valid for 60 seconds. Its token is bound to the requesting actor, organization and reason, is single-use, is cleared on server restart and cannot be confirmed after the actor loses OP authority.

Speaker and Audio Controller configuration screens display the server-resolved current owner and permission state. Save remains on screen until the server acknowledges success, while a rejected save shows its reason without discarding the draft. The Transfer screen supports request, request-ID clipboard copy, target acceptance/rejection and source cancellation. These are convenience surfaces only: every action rechecks the loaded object identity, distance, ownership revision and current server authorization.

OP may bypass target acceptance only with a nonblank reason. The override is audited. A committed completion event is authoritative: it is written before the server-thread NBT update, and startup reconciliation reapplies it if a crash occurred between those steps. If the event transaction cannot be written, ownership is not changed.

### Redstone and scheduled operation

Redstone has no reliable initiating actor. Once an authorized actor configures an owned object to react to redstone, subsequent redstone activation is execution of that approved configuration and does not repeat a player permission check. Server protection mods remain responsible for controlling who may alter nearby blocks, levers or wiring.

Controller-to-Speaker links are authorized when created and revalidated for scope compatibility when loaded or executed. Milestone 2.5 permits the same owner reference, or a Public target when the actor has link permission on both resources. Cross-organization links are rejected even when one player belongs to both organizations; transfer one object or add a future explicit inter-organization grant instead. An ownership transfer can invalidate a link; the Controller then reports a diagnostic rather than silently crossing boundaries.

Player break actions require ABS ownership permission in addition to vanilla or claim-mod permission. Environmental destruction such as explosions follows server policy and is not treated as an authenticated management action. Commands, WorldEdit-like tools and malicious Java mods remain outside ABS's enforceable boundary.

## Asset-use rules for world objects

Static references require Library READ independently of block permissions. The approved mapping for automated playback is in [the static resource specification](static-audio-authorization.md). The following scope restrictions apply to Dynamic Speech.

- a Personal object may use approved Public Dynamic Speech. Organization Dynamic Speech requires Organization ownership of the object;
- an Organization object may use its organization's assets plus explicitly permitted Public assets;
- a Public object may use only Public assets unless OP creates an explicit grant;
- an object never inherits the current permissions of the player who originally configured it;
- runtime listeners do not need organization membership merely to hear an announcement;
- live synthesis initiated by a world object runs as the object's owner-derived Automation actor, not as a nearby listener.

## Review and ownership audit

State alone is insufficient on a multi-company server. Review and ownership changes create append-only audit events.

```java
public record SpeechAuditEvent(
    UUID eventId,
    Instant occurredAt,
    SpeechActorRef actor,
    AuthorizationScope scope,
    String action,
    String targetId,
    Map<String, String> details
) {
}
```

Required events include pronunciation review, Catalog review, membership changes, automation grants, ownership transfer, organization archive and OP override. Rejection records may contain an operator-supplied reason. Secrets, Provider credentials and raw bearer material are never logged.

Append-only is a logical API and transaction guarantee:

- normal APIs cannot edit or delete an existing event;
- event IDs, sequence numbers and payloads are immutable;
- each new state snapshot retains every previous event plus the new event;
- the audit event and its management-state mutation are one atomic snapshot replacement;
- an audit serialization/write failure leaves both in-memory and persisted target state unchanged;
- the immediately previous valid generation is retained for recovery;
- OP may export the complete audit history, but export does not remove events.

Cryptographic tamper resistance against a malicious same-JVM mod or filesystem administrator is outside scope. If history size later requires segmentation, immutable JSONL segments may replace embedded events only if the same transaction and export semantics remain.

## Persistence

Milestone 2.5 replaces the development-only Catalog/pronunciation/authorization metadata with one world-scoped management transaction snapshot:

```text
abs_speech/management-state.json
abs_speech/management-state.previous.json
abs_speech/audit-exports/<export-id>.jsonl
```

`management-state.json` contains organizations and tombstones, roles and grants, scope-aware Catalog entries, pronunciation entries, block ownership transfers, a separate libraryChanges collection in v2 and the logical append-only audit history. Every management mutation builds and validates the complete next immutable snapshot, writes it atomically, then publishes it in memory. The previous valid generation is retained before replacement. This makes review state and its audit event atomic without a cross-file transaction.

World-object NBT remains the runtime owner mirror. Ownership-transfer completion is first committed in management state and then applied on the server thread; startup reconciliation repairs a missing NBT application. No compatibility migration is required before the first release. `SpeechAssetKey` field order and key-format version 1 remain unchanged; its semantic ID is produced by the scoped-ID canonicalizer.

## Required tests

- two organizations store different readings for identical display text;
- scoped Semantic IDs and canonical asset IDs never collide;
- organization roles grant only their documented permissions;
- a player belonging to several organizations selects the intended placement scope;
- client-forged placement scope is rejected by the server;
- membership removal immediately blocks configuration and breaking;
- OP can recover, transfer and review across scopes;
- Public resolve works without mutation privileges;
- anonymous integration cannot synthesize or cancel organization work;
- registered automation can perform only explicitly granted operations;
- one organization cannot view or mutate another organization's private management data;
- Controller-to-Speaker cross-scope links are rejected unless explicitly allowed;
- redstone continues to execute an authorized stored configuration;
- review and transfer operations record actor, scope, time and target;
- archived organizations reject new mutations and retain recoverable resources;
- Archived organization objects play prepared assets but never trigger synthesis;
- tombstoned IDs remain reserved and historical provenance remains inspectable;
- Viewer cannot access pending/rejected review candidates while Reviewer can;
- access handles are absent from every persisted representation and are reissued at execution;
- audit failure prevents the reviewed or transferred state mutation;
- transfer acceptance rejects expired and stale ownership revisions;
- OP transfer override requires and records a reason.

## Implementation sequence

1. Implement this accepted document and ADR-029 before beginning Milestone 3.
2. Add scope, organization, actor, role, permission and owner value types.
3. Add the atomic management-state snapshot containing organization, grant, review, transfer and audit state.
4. Replace unscoped Semantic ID construction with the centralized scoped factory.
5. Implement the static Library plan in the approved review order. Keep Catalog and pronunciation scope design separate.
6. Add access handles and revise Runtime Speech authorization and cancellation ownership.
7. Replace Speaker/Controller UUID ownership with `WorldObjectOwner`.
8. Add placement-context selection and server-side validation.
9. Apply permissions consistently to packet, WebUI, break, trigger, link and transfer paths.
10. Add organization/member/Public management WebUI.
11. Complete the required unit, component, GameTest and multiplayer checks.
12. Begin Milestone 3 using scope-aware requirements, jobs and coverage.

## Deferred integrations

Vanilla `/team`, FTB Teams and CC:Tweaked-specific bindings are not required for Milestone 2.5. Core exposes adapter-neutral actor and grant seams. Optional integration modules may be added later without changing organization persistence or permission semantics.

### Proposed LuckPerms adapter

LuckPerms support should be an optional adapter, not a hard Core dependency. Core will query an `ExternalPermissionProvider` returning `ALLOW`, `DENY` or `UNDEFINED`; the default implementation always returns `UNDEFINED`. A future adapter may map nodes such as `abs.organization.<organization-id>.<permission>`, `abs.public.<permission>` and a narrowly documented administrative node. Organization membership, ownership and audit provenance remain in ABS rather than being inferred from LuckPerms groups.

The merge rule must be explicit before implementation. The proposed safe default is: explicit external `DENY` overrides an internal role grant, external `ALLOW` adds authority, `UNDEFINED` leaves the ABS decision unchanged, and vanilla OP remains the final recovery authority. Archive and OP transfer override still require their ABS confirmation/reason safeguards even when authority originates externally.

### Proposed authorization modes

A future server configuration may offer:

- `SCOPED` — current organization, owner and grant enforcement; default for multiplayer;
- `TRUSTED_SERVER` — all authenticated players may perform routine playback/configuration actions, while archive, override, audit and other destructive administration remain OP-only;
- `OWNER_OR_OP` — Personal ownership and OP recovery without organization role expansion; existing Organization-owned objects fail closed to OP rather than becoming public;
- `DISABLED` — bypass ABS scope/role/owner authorization for authenticated Minecraft players performing routine gameplay operations. It does not turn external integrations into administrators and does not bypass object identity, revision, distance, audit or confirmation checks. Organization archive, operator transfer override, audit administration and other destructive global operations remain OP-only.

`DISABLED` means that ABS-specific authorization is disabled, not that all safety invariants are disabled. Mode changes require a server restart, emit a prominent startup warning outside `SCOPED`, and never rewrite stored ownership automatically. An integration actor such as CC:Tweaked still receives only the authority explicitly assigned by its adapter; it does not inherit the gameplay-player bypass automatically.

## Authorization module extraction checkpoint — 2026-12-07

The Java 17 API/core extraction is implemented. Current dependency direction, public contracts, compatibility facades, storage boundary and limitations are described in docs/authorization-modules.md and ADR-030/031. The sealed ABS scope hierarchy and existing Runtime Speech signatures remain supported. Core's canonical value scopes do not relax the ABS hierarchy or implicitly authorize an unregistered type.

The existing management-state schema and world paths are preserved for this extraction. Earlier pre-release schema-replacement language in this design describes the original Milestone 2.5 introduction, not authorization to migrate or discard data in this refactor. The v1 fixture and unchanged persistence regression tests cover loading, updating, previous-generation retention and reopening.

Organization mutations and applicable transfer operations reevaluate authorization/lifecycle constraints on the exact latest content inside the existing transaction. A rejected operation adds no state, success audit or revision, while retaining prior committed work. Only the user-approved check/commit race correction changes decision behavior. Public/Archived/OP policy and role permission mappings remain the baseline; the legacy evaluator is retained only in tests for exact-decision comparison.

LuckPerms, FTB Teams, external-ID mapping, permission composition/priority and provider-outage behavior remain deferred. Automated and manual verification are distinguished in docs/authorization-extraction-verification.md.

## Standard mode and the optional Permissions addon (2026-12-23)

The current ABS distribution separates standard collaborative editing from the detailed model above. Without a registered provider, `serverconfig/abs-authorization.toml` `[editing] allow_edit_others = true|false` governs ordinary player editing through `DefaultSpeechAuthorizationService`; authenticated players always keep view/use/playback, new registration and placement are allowed, and `false` restricts other/unowned editing to owners and OP. Organization/member/grant/ownership-transfer/Library-ACL/review management is disabled with a distinct feature diagnostic and UI controls are hidden from server capabilities. Existing organization IDs, scopes, memberships, grants, ACL bits, ownership history, review states and transfer history stay in the existing unified snapshot and are never merged into Public or rewritten by this mode.

Installing the optional `permissions-addon` (`abs_permissions`) registers the detailed provider. Its `authorization-core`-backed service, organization/grant/transfer management, `DetailedLibraryPolicy` and `PermissionsReviewOperations` restore the detailed rules below over the same `ManagementState` store; `allow_edit_others` is not consulted and cannot override an addon denial. Provider initialization/decision failures fail closed with diagnostics rather than falling back to standard allow. Standard Library folder ownership remains `LibraryFolder.ownerUuid`; existing folder/entry ownership or ACL bits are not rewritten. See [ABS standard editing mode and ABS Permissions](authorization-addon.md) and [authorization modules](authorization-modules.md).
