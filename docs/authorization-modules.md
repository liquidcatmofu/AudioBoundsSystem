# Authorization modules

Status: Implemented on Java 17. Verification evidence and remaining manual checks are recorded in docs/authorization-extraction-verification.md.

## Dependencies

```text
tts-addon -> common -> authorization-api
                   -> authorization-core -> authorization-api
fabric / forge -> common (assembles API/core outputs once)
```

authorization-api and authorization-core use java-library, without Loom, Architectury or Minecraft dependencies. Their main classpaths contain no external libraries. Tests reuse the project's existing JUnit version. Each module's check task runs verifyIsolation to reject reverse or external runtime/compile dependencies and loader plugins. No background workers, external permission queries, new libraries or independent persistence stores were added.

common assembles the API/core main outputs before the development/production loader transforms, avoiding split legacy-package ownership in Forge. The existing Fabric and Forge ABS JARs contain the API and core classes. The TTS addon JARs do not bundle another copy. These modules are not independently distributed Minecraft mods, and add no loader metadata or optional integrations.

## Public API and compatibility

The provider-neutral package is io.github.liquidcatmofu.authorization.api. It defines namespaced PermissionId, exact ScopeKey identities, immutable AuthorizationContent and revisioned AuthorizationState, Membership, expiring Grant, AccessHandle, AuthorizationService, pure AuthorizationPolicy, organization operations/reference contracts and the audited AuthorizationStateStore port.

Six generic public types retain their original fully qualified names under io.github.liquidcatmofu.abs.authorization: SpeechActorRef, SpeechActorType, SpeechAuthorizationDecision, OrganizationId, OrganizationStatus and Organization. Their implementation now belongs to authorization-api. These compatibility names are not dependencies on the ABS common module or its audio domain.

ABS retains SpeechPermission, OrganizationRole, the sealed AuthorizationScope hierarchy, SpeechAccessHandle, SpeechAuthorizationService and its Registry. Enum names, constructor signatures, command spelling and existing RuntimeTtsService signatures remain compatible. The handle implements only an additional read-only API contract; its constructor is not made public. Generic handles have a private core implementation and are validated by issuer object identity before any caller-provided handle methods are trusted. Issuer changes on service recreation. Expiry and current roles/grants/organization state are checked again on use. Handles remain transient and non-serializable.

The concrete standard core implementation is created by AuthorizationComposition and the DefaultSpeechAuthorizationService connection facade. Ordinary ABS commands, networking, placement selection and ownership restoration use management/reference interfaces registered with the existing SpeechAuthorizationServiceRegistry. Registry identity-sensitive registration and clearing apply to both authorization and its stateless management connections. There is no second global state registry.

OrganizationManagementService delegates organization operations to core. Its existing injected SpeechAuthorizationService still performs the initial host authorization check. Standard commit-time authorization evaluates the actual transaction content with the configured ABS policy and does not call that service or any external provider inside the transaction. Third-party implementations that need a different state-bound management policy require an explicit integration design; this change does not implement arbitrary external permission composition.

## Policy ownership

core owns organization/membership mutation, role union, exact-scope grants, grant validity, capability issuance/validation and common decision ordering. Host storage owns committing mutation and audit together. StandardOrganizationService and GrantMutations perform generic updates without knowledge of speech, world objects or JSON.

ABS owns the role-to-permission table, Public grant allowlist, resource scope conversion, configured Public ownership restriction, personal ownership checks, archived speech permission subset, and preparation-job cancellation policy. MANAGER is the explicit existing set of 16 ABS organization permissions; registering another permission does not expand it. Membership roles are unioned within the target organization and never inherited from another organization.

Permission IDs have explicit mappings such as SPEECH_SYNTHESIZE to abs:speech.synthesize. Persistence and commands still use SPEECH_SYNTHESIZE. Core rejects unregistered permissions and unsupported scopes, including for an operator. The ABS compatibility hierarchy remains sealed. Scope conversion checks exact canonical field equality; world-object identities include owner and object UUID, so a grant for the old owner does not match the new ownership scope. There is no implicit prefix or parent-scope grant matching.

Provider and subject strings remain descriptors authenticated by the host adapter, not proof of identity. The existing Anonymous Public view/approved-resolution policy and player UUID role lookup are unchanged. The framework does not sandbox a malicious Java mod in the same JVM. Authenticated OP issuance remains a trusted host operation; the generic AuthorizationService contract has no operator-issuance method.

## Storage and concurrency

ManagementStateAuthorizationAdapter is the single ABS storage connection. It projects only organizations, memberships and grants into the API types. The transaction callback receives unrevisioned AuthorizationContent from the latest unified content; AuthorizationState carries only the host's committed revision. The adapter converts the returned authorization fields back into that same latest content and retains its transfer history, Catalog and dictionary. Projections are short-lived values, not another cache or authoritative copy.

ManagementStateStore, Content and Snapshot remain ABS-owned. schemaVersion 1, JSON DTO fields and enum values, abs_speech/management-state.json and management-state.previous.json are unchanged. The previous generation is retained by the existing writer. Dictionary mutation and Catalog invalidation still share a transaction. Transfer completion is still committed before applying its ownership revision to NBT, with the existing restore reconciler repairing a missed NBT application.

Initial authorization can become stale before the transaction. Organization mutation now reevaluates applicable permissions and lifecycle/identity conditions against the callback's actual content. Transfer request/accept/reject/cancel reevaluate applicable authority and compare the current request; expiry and completion also reject stale request transitions. Completion detects an intervening invalidation of an involved organization's lifecycle, but unrelated organization changes do not invalidate a valid completion. A committed acceptance remains the trusted receipt used for the existing completion/recovery path; completion does not invent a new System grant requirement.

A rejection throws before success-audit construction, revision increment and writing. Intervening committed state, audit and revision remain intact. No new lock is acquired and no store/registry read or external I/O occurs during pure reauthorization. An I/O failure during persistence does not publish proposed in-memory state. The existing main-file and previous-file writes are not a single filesystem transaction; this refactor does not claim a new two-file crash-atomic guarantee.

Permission expiry is evaluated at the operation's supplied Instant, preserving the existing API's clock semantics. Player authentication/OP status is captured by the trusted execution adapter; commit-time evaluation does not reread the live player list. External identity revocation and external-provider outage policy are outside the implemented boundary.

## Remaining coupling and deferred work

- ABS compatibility facades, concrete speech/world-object scopes and role definitions intentionally remain in common.
- The physical state store still contains multiple ABS domains. Its schema and files were not split.
- The ABS store cannot encode arbitrary other-mod permissions or scopes; such writes fail before commit. Extending persistent data needs a separately approved schema design.
- Pure API types retain six legacy package names to preserve compatibility. Independent distribution and broad naming changes were not performed.
- LuckPerms, FTB Teams, external organization ID mapping, permission precedence and outage behavior remain unimplemented and unspecified.
- Loader-specific interactive GUI, multiple-player permission isolation, and client playback/restart acceptance remain manual checks. Automated builds and Forge GameTest are distinct from those checks.

## Verification entry points

```text
./gradlew :authorization-api:compileJava :authorization-api:test :authorization-api:verifyIsolation :authorization-core:compileJava :authorization-core:test :authorization-core:verifyIsolation
./gradlew clean test build
./gradlew :forge:runGameTestServer
git diff --check
```

The first command compiles and tests only the pure Java modules and starts no Minecraft process. The repository's root settings still configure the existing Mod projects/plugins; independent offline plugin bootstrap or independent publishing is not claimed. The frozen legacy evaluator exists only under test sources and is excluded from production JARs. Exact legacy/new decision comparison excludes only the separately approved check/commit race correction, which has dedicated safe-behavior regressions.
