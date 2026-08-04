# Organization, Authorization and World-Object Ownership

Status: Draft for pre-implementation review (2026-08-04).

This document defines the authorization model that must be settled before Dynamic Speech Milestone 3. ABS is unreleased, so this design does not preserve or migrate the current development-only owner and Catalog schemas.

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

The current pre-release implementation has the following behavior:

- placing a Speaker or Audio Controller automatically stores the placing player's UUID;
- configuration packets generally accept the stored owner or an online OP;
- there is no organization, Public scope or placement-time ownership choice;
- an ownerless development block can be claimed by its first configuration writer;
- Speaker shift-use playback control is not checked against the stored owner;
- ABS does not currently add an ownership check to player block breaking;
- Dynamic Speech Catalog and pronunciation WebUI endpoints are online-OP-only;
- `RuntimeTtsService` has no caller identity, so live synthesis and cancellation cannot be authorized per organization;
- redstone activation is treated as an environmental signal and has no initiating player identity.

Milestone 2.5 replaces these rules rather than migrating them.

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

### Public

Public means reusable, not publicly writable.

- approved Public speech may be resolved and played without organization membership;
- Public Catalog metadata may be viewed by authenticated users unless server policy makes it private;
- Public pronunciation, asset, review and job mutations require an explicit Public grant or OP;
- anonymous or legacy integrations may not cause live synthesis, imports, reviews or other mutations;
- a Public-specific manager list is stored separately from organization membership.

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
    ARCHIVED
}
```

`OrganizationId` is an immutable, path-independent identifier matching `[a-z][a-z0-9_-]{1,31}`. A company rename changes only `displayName`. Archived organizations cannot accept new jobs or mutations; their resources remain resolvable according to policy and transferable by OP.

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

## Permissions and roles

Permissions are checked against an actor and resource scope.

```java
boolean hasPermission(
    SpeechAccessHandle access,
    SpeechPermission permission,
    ResourceScope scope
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
| Viewer | view organization management data and preview approved/reviewable audio |
| Editor | Viewer plus pronunciation editing and preparation-job management |
| Reviewer | Viewer plus pronunciation and Catalog review; editing is not implied |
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

The previously accepted unauthenticated Runtime signature must be revised before release:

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

The constructor enforces exactly one applicable identifier. Ownerless blocks are invalid. OP may recover an invalid development block but ordinary interaction does not implicitly claim it.

### Placement selection

The Block Item exposes an ownership selector before placement. It lists:

- Personal;
- organizations in which the player has `WORLD_OBJECT_PLACE`;
- Public only when the player has a Public placement grant;
- all choices for OP.

The selected placement context is stored server-side for the player and mirrored in the item tooltip for clarity. Any item NBT or client packet is only a requested scope. The server revalidates membership and permission at placement time. With no selection, Personal is the safe default. An invalid or expired organization selection rejects placement and preserves the item rather than silently assigning another owner.

The selection remains active for repeated construction until changed, making bulk installation practical. Sneak-use of the unplaced item or an ABS placement screen changes the active selection.

### World-object operations

| Operation | Personal | Organization | Public |
|---|---|---|---|
| view configuration | owner or OP | `WORLD_OBJECT_VIEW` or OP | authenticated viewers by policy |
| configure | owner or OP | `WORLD_OBJECT_CONFIGURE` or OP | Public configure grant or OP |
| manual trigger/stop | owner or OP | `WORLD_OBJECT_TRIGGER` or OP | Public trigger grant or OP |
| link Controller/Speaker | owner or OP on both | `WORLD_OBJECT_LINK` on both scopes | explicit permission on both resources |
| break | owner or OP | `WORLD_OBJECT_BREAK` or OP | Public break grant or OP |
| transfer ownership | owner plus target acceptance, or OP | `WORLD_OBJECT_TRANSFER` on source and placement/manage on target | Public transfer grant or OP |

Removing a player's organization membership immediately removes their management access; it does not change ownership of already placed objects.

Organization archival locks new placement and mutation. Existing objects continue their configured redstone behavior and may be transferred or removed by OP. Organization deletion is prohibited while owned resources or world objects remain.

### Redstone and scheduled operation

Redstone has no reliable initiating actor. Once an authorized actor configures an owned object to react to redstone, subsequent redstone activation is execution of that approved configuration and does not repeat a player permission check. Server protection mods remain responsible for controlling who may alter nearby blocks, levers or wiring.

Controller-to-Speaker links are authorized when created and revalidated for scope compatibility when loaded or executed. Milestone 2.5 permits the same owner reference, or a Public target when the actor has link permission on both resources. Cross-organization links are rejected even when one player belongs to both organizations; transfer one object or add a future explicit inter-organization grant instead. An ownership transfer can invalidate a link; the Controller then reports a diagnostic rather than silently crossing boundaries.

Player break actions require ABS ownership permission in addition to vanilla or claim-mod permission. Environmental destruction such as explosions follows server policy and is not treated as an authenticated management action. Commands, WorldEdit-like tools and malicious Java mods remain outside ABS's enforceable boundary.

## Asset-use rules for world objects

- a Personal object may use Public speech and the owner's Personal Library assets; organization-private Dynamic Speech requires organization ownership of the object;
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
    ResourceScope scope,
    String action,
    String targetId,
    Map<String, String> details
) {
}
```

Required events include pronunciation review, Catalog review, membership changes, automation grants, ownership transfer, organization archive and OP override. Rejection records may contain an operator-supplied reason. Secrets, Provider credentials and raw bearer material are never logged.

## Persistence

Milestone 2.5 introduces world-scoped, schema-versioned, atomically replaced snapshots:

```text
abs_speech/organizations.json
abs_speech/authorization-grants.json
abs_speech/review-audit.json
```

Catalog and pronunciation schemas are redesigned to carry explicit scope and review provenance. No compatibility migration is required before the first release. `SpeechAssetKey` field order and key-format version 1 remain unchanged; its semantic ID is produced by the scoped-ID canonicalizer.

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
- archived organizations reject new mutations and retain recoverable resources.

## Implementation sequence

1. Accept this document and ADR-029 before changing public contracts.
2. Add scope, organization, actor, role, permission and owner value types.
3. Add atomic organization, grant and audit persistence.
4. Replace unscoped Semantic ID construction with the centralized scoped factory.
5. Redesign Catalog and pronunciation schemas without migration code.
6. Add access handles and revise Runtime Speech authorization and cancellation ownership.
7. Replace Speaker/Controller UUID ownership with `WorldObjectOwner`.
8. Add placement-context selection and server-side validation.
9. Apply permissions consistently to packet, WebUI, break, trigger, link and transfer paths.
10. Add organization/member/Public management WebUI.
11. Complete the required unit, component, GameTest and multiplayer checks.
12. Begin Milestone 3 using scope-aware requirements, jobs and coverage.

## Deferred integrations

Vanilla `/team`, FTB Teams and CC:Tweaked-specific bindings are not required for Milestone 2.5. Core exposes adapter-neutral actor and grant seams. Optional integration modules may be added later without changing organization persistence or permission semantics.
