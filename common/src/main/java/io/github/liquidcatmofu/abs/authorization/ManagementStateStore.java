package io.github.liquidcatmofu.abs.authorization;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import io.github.liquidcatmofu.abs.io.AtomicFiles;
import io.github.liquidcatmofu.abs.speech.ManualProductionStatus;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;
import io.github.liquidcatmofu.abs.speech.PronunciationEntry;
import io.github.liquidcatmofu.abs.speech.PronunciationStrategy;
import io.github.liquidcatmofu.abs.speech.ReviewStatus;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKey;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKeyCanonicalizer;
import io.github.liquidcatmofu.abs.speech.SpeechAssetOrigin;
import io.github.liquidcatmofu.abs.speech.SpeechAssetStatus;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogEntry;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechGranularity;
import io.github.liquidcatmofu.abs.speech.SpeechReviewProvenance;
import io.github.liquidcatmofu.abs.speech.VoiceProfileId;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Persists authorization management state and its logical audit log in one atomic snapshot. */
public final class ManagementStateStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path snapshotPath;
    private final Path previousPath;
    private final Clock clock;
    private ManagementStateSnapshot current;

    private ManagementStateStore(Path snapshotPath, Path previousPath, Clock clock,
                                 ManagementStateSnapshot current) {
        this.snapshotPath = snapshotPath;
        this.previousPath = previousPath;
        this.clock = clock;
        this.current = current;
    }

    public static ManagementStateStore open(Path worldRoot) throws IOException {
        return open(worldRoot, Clock.systemUTC());
    }

    public static ManagementStateStore open(Path worldRoot, Clock clock) throws IOException {
        if (worldRoot == null) throw new IllegalArgumentException("world root is required");
        if (clock == null) throw new IllegalArgumentException("clock is required");
        Path directory = worldRoot.resolve("abs_speech").toAbsolutePath().normalize();
        Path snapshotPath = directory.resolve("management-state.json");
        Path previousPath = directory.resolve("management-state.previous.json");
        ManagementStateSnapshot current = Files.exists(snapshotPath)
                ? decode(Files.readString(snapshotPath, StandardCharsets.UTF_8))
                : ManagementStateSnapshot.empty();
        return new ManagementStateStore(snapshotPath, previousPath, clock, current);
    }

    public synchronized ManagementStateSnapshot snapshot() {
        return current;
    }

    public synchronized ManagementStateSnapshot transact(
            SpeechActorRef actor,
            AuthorizationScope scope,
            String action,
            String targetId,
            Map<String, String> details,
            UnaryOperator<ManagementStateContent> mutation
    ) throws IOException {
        if (mutation == null) throw new IllegalArgumentException("management mutation is required");
        ManagementStateContent proposedContent = mutation.apply(current.content());
        if (proposedContent == null) throw new IllegalArgumentException("management mutation returned null");
        if (proposedContent.equals(current.content())) {
            throw new IllegalArgumentException("management mutation did not change state");
        }
        validateIdentityContinuity(current.content(), proposedContent);

        Instant occurredAt = Instant.now(clock);
        SpeechAuditEvent event = new SpeechAuditEvent(
                UUID.randomUUID(), occurredAt, actor, scope, action, targetId, details);
        List<SpeechAuditEvent> auditEvents = new ArrayList<>(current.auditEvents());
        auditEvents.add(event);
        ManagementStateSnapshot proposed = new ManagementStateSnapshot(
                ManagementStateSnapshot.CURRENT_SCHEMA_VERSION,
                current.revision() + 1,
                occurredAt,
                proposedContent,
                auditEvents);

        byte[] encoded = encode(proposed).getBytes(StandardCharsets.UTF_8);
        if (Files.exists(snapshotPath)) {
            AtomicFiles.write(previousPath, Files.readAllBytes(snapshotPath));
        }
        AtomicFiles.write(snapshotPath, encoded);
        current = proposed;
        return proposed;
    }

    public Path snapshotPath() {
        return snapshotPath;
    }

    public Path previousPath() {
        return previousPath;
    }

    private static void validateIdentityContinuity(ManagementStateContent oldContent,
                                                   ManagementStateContent proposedContent) {
        Map<OrganizationId, Organization> proposedOrganizations = new LinkedHashMap<>();
        proposedContent.organizations().forEach(value -> proposedOrganizations.put(value.id(), value));
        for (Organization previous : oldContent.organizations()) {
            Organization proposed = proposedOrganizations.get(previous.id());
            if (proposed == null) {
                throw new IllegalArgumentException("organization identities must not be deleted");
            }
            if (previous.status() == OrganizationStatus.TOMBSTONED
                    && proposed.status() != OrganizationStatus.TOMBSTONED) {
                throw new IllegalArgumentException("tombstoned organization identities must not be reused");
            }
        }
    }

    private static String encode(ManagementStateSnapshot snapshot) {
        SnapshotJson json = new SnapshotJson();
        json.schemaVersion = snapshot.schemaVersion();
        json.revision = snapshot.revision();
        json.updatedAt = snapshot.updatedAt().toString();
        json.organizations = snapshot.content().organizations().stream().map(ManagementStateStore::encode).toList();
        json.memberships = snapshot.content().memberships().stream().map(ManagementStateStore::encode).toList();
        json.grants = snapshot.content().grants().stream().map(ManagementStateStore::encode).toList();
        json.ownershipTransfers = snapshot.content().ownershipTransfers().stream()
                .map(ManagementStateStore::encode).toList();
        json.catalog = encode(snapshot.content().catalog());
        json.pronunciationDictionary = encode(snapshot.content().pronunciationDictionary());
        json.auditEvents = snapshot.auditEvents().stream().map(ManagementStateStore::encode).toList();
        return GSON.toJson(json);
    }

    private static ManagementStateSnapshot decode(String content) throws IOException {
        try {
            SnapshotJson json = GSON.fromJson(content, SnapshotJson.class);
            if (json == null || json.organizations == null || json.memberships == null
                    || json.grants == null || json.ownershipTransfers == null || json.catalog == null
                    || json.pronunciationDictionary == null || json.auditEvents == null) {
                throw new IllegalArgumentException("management snapshot is incomplete");
            }
            ManagementStateContent stateContent = new ManagementStateContent(
                    json.organizations.stream().map(ManagementStateStore::decodeOrganization).toList(),
                    json.memberships.stream().map(ManagementStateStore::decodeMembership).toList(),
                    json.grants.stream().map(ManagementStateStore::decodeGrant).toList(),
                    json.ownershipTransfers.stream().map(ManagementStateStore::decodeTransfer).toList(),
                    decodeCatalog(json.catalog), decodePronunciationDictionary(json.pronunciationDictionary));
            return new ManagementStateSnapshot(json.schemaVersion, json.revision,
                    Instant.parse(json.updatedAt), stateContent,
                    json.auditEvents.stream().map(ManagementStateStore::decodeAuditEvent).toList());
        } catch (JsonParseException | IllegalArgumentException | NullPointerException e) {
            throw new IOException("Invalid speech management state snapshot", e);
        }
    }

    private static CatalogJson encode(SpeechCatalogSnapshot value) {
        CatalogJson json = new CatalogJson();
        json.schemaVersion = value.schemaVersion();
        json.keyFormatVersion = value.keyFormatVersion();
        json.revision = value.revision();
        json.updatedAt = value.updatedAt().toString();
        json.entries = value.entries().stream().map(entry -> {
            CatalogEntryJson item = new CatalogEntryJson();
            item.keyId = entry.persistenceId();
            item.voiceProfile = entry.key().voiceProfile().value();
            item.locale = entry.key().locale().toLanguageTag();
            item.semanticId = entry.key().semanticId();
            item.pronunciationRevision = entry.key().pronunciationRevision();
            item.synthesisProfileRevision = entry.key().synthesisProfileRevision();
            item.absAudioAssetId = entry.absAudioAssetId();
            item.contentHash = entry.contentHash();
            item.granularity = entry.granularity().name();
            item.status = entry.status().name();
            item.origin = entry.origin().name();
            item.manualProductionStatus = entry.manualProductionStatus().map(Enum::name).orElse(null);
            item.createdAt = entry.createdAt().toString();
            item.metadata = new LinkedHashMap<>(entry.metadata());
            item.reviewProvenance = entry.reviewProvenance().map(ManagementStateStore::encode).orElse(null);
            return item;
        }).toList();
        return json;
    }

    private static SpeechCatalogSnapshot decodeCatalog(CatalogJson json) {
        List<SpeechCatalogEntry> entries = json.entries.stream().map(item -> {
            SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId(item.voiceProfile),
                    Locale.forLanguageTag(item.locale), item.semanticId,
                    item.pronunciationRevision, item.synthesisProfileRevision);
            if (!SpeechAssetKeyCanonicalizer.persistenceId(key).equals(item.keyId)) {
                throw new IllegalArgumentException("catalog key ID does not match canonical fields");
            }
            Optional<ManualProductionStatus> manual = item.manualProductionStatus == null
                    ? Optional.empty()
                    : Optional.of(ManualProductionStatus.valueOf(item.manualProductionStatus));
            return new SpeechCatalogEntry(key, item.absAudioAssetId, item.contentHash,
                    SpeechGranularity.valueOf(item.granularity), SpeechAssetStatus.valueOf(item.status),
                    SpeechAssetOrigin.valueOf(item.origin), manual, Instant.parse(item.createdAt), item.metadata,
                    Optional.ofNullable(item.reviewProvenance).map(ManagementStateStore::decodeReviewProvenance));
        }).toList();
        return new SpeechCatalogSnapshot(json.schemaVersion, json.keyFormatVersion,
                json.revision, Instant.parse(json.updatedAt), entries);
    }

    private static PronunciationDictionaryJson encode(PronunciationDictionarySnapshot value) {
        PronunciationDictionaryJson json = new PronunciationDictionaryJson();
        json.schemaVersion = value.schemaVersion();
        json.revision = value.revision();
        json.updatedAt = value.updatedAt().toString();
        json.entries = value.entries().stream().map(entry -> {
            PronunciationEntryJson item = new PronunciationEntryJson();
            item.semanticId = entry.semanticId();
            item.locale = entry.locale().toLanguageTag();
            item.displayText = entry.displayText();
            item.reading = entry.reading();
            item.strategy = entry.strategy().name();
            item.providerNotation = entry.providerNotation();
            item.providerOverrides = entry.providerOverrides();
            item.revision = entry.revision();
            item.reviewStatus = entry.reviewStatus().name();
            item.reviewProvenance = entry.reviewProvenance().map(ManagementStateStore::encode).orElse(null);
            return item;
        }).toList();
        return json;
    }

    private static PronunciationDictionarySnapshot decodePronunciationDictionary(
            PronunciationDictionaryJson json) {
        List<PronunciationEntry> entries = json.entries.stream().map(item -> new PronunciationEntry(
                item.semanticId, Locale.forLanguageTag(item.locale), item.displayText, item.reading,
                PronunciationStrategy.valueOf(item.strategy), item.providerNotation, item.providerOverrides,
                item.revision, ReviewStatus.valueOf(item.reviewStatus),
                Optional.ofNullable(item.reviewProvenance).map(ManagementStateStore::decodeReviewProvenance))).toList();
        return new PronunciationDictionarySnapshot(json.schemaVersion, json.revision,
                Instant.parse(json.updatedAt), entries);
    }

    private static OrganizationJson encode(Organization value) {
        OrganizationJson json = new OrganizationJson();
        json.id = value.id().value();
        json.displayName = value.displayName();
        json.status = value.status().name();
        return json;
    }

    private static Organization decodeOrganization(OrganizationJson json) {
        return new Organization(new OrganizationId(json.id), json.displayName,
                OrganizationStatus.valueOf(json.status));
    }

    private static MembershipJson encode(OrganizationMembership value) {
        MembershipJson json = new MembershipJson();
        json.organizationId = value.organizationId().value();
        json.playerId = value.playerId().toString();
        json.roles = value.roles().stream().map(Enum::name).sorted().toList();
        return json;
    }

    private static OrganizationMembership decodeMembership(MembershipJson json) {
        Set<OrganizationRole> roles = Arrays.stream(json.roles.toArray(String[]::new))
                .map(OrganizationRole::valueOf)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new OrganizationMembership(new OrganizationId(json.organizationId),
                UUID.fromString(json.playerId), roles);
    }

    private static GrantJson encode(AuthorizationGrant value) {
        GrantJson json = new GrantJson();
        json.grantId = value.grantId().toString();
        json.actor = encode(value.actor());
        json.scope = encode(value.scope());
        json.permissions = value.permissions().stream().map(Enum::name).sorted().toList();
        json.createdAt = value.createdAt().toString();
        json.expiresAt = value.expiresAt().map(Instant::toString).orElse(null);
        return json;
    }

    private static AuthorizationGrant decodeGrant(GrantJson json) {
        Set<SpeechPermission> permissions = json.permissions.stream().map(SpeechPermission::valueOf)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new AuthorizationGrant(UUID.fromString(json.grantId), decodeActor(json.actor),
                decodeScope(json.scope), permissions, Instant.parse(json.createdAt),
                Optional.ofNullable(json.expiresAt).map(Instant::parse));
    }

    private static TransferJson encode(OwnershipTransferRequest value) {
        TransferJson json = new TransferJson();
        json.requestId = value.requestId().toString();
        json.objectId = value.objectId().value().toString();
        json.expectedOwnershipRevision = value.expectedOwnershipRevision();
        json.source = encode(value.source());
        json.target = encode(value.target());
        json.initiatedBy = encode(value.initiatedBy());
        json.createdAt = value.createdAt().toString();
        json.expiresAt = value.expiresAt().toString();
        json.status = value.status().name();
        return json;
    }

    private static OwnershipTransferRequest decodeTransfer(TransferJson json) {
        return new OwnershipTransferRequest(UUID.fromString(json.requestId),
                new WorldObjectId(UUID.fromString(json.objectId)), json.expectedOwnershipRevision,
                decodeOwner(json.source), decodeOwner(json.target), decodeActor(json.initiatedBy),
                Instant.parse(json.createdAt), Instant.parse(json.expiresAt),
                OwnershipTransferStatus.valueOf(json.status));
    }

    private static AuditEventJson encode(SpeechAuditEvent value) {
        AuditEventJson json = new AuditEventJson();
        json.eventId = value.eventId().toString();
        json.occurredAt = value.occurredAt().toString();
        json.actor = encode(value.actor());
        json.scope = encode(value.scope());
        json.action = value.action();
        json.targetId = value.targetId();
        json.details = new LinkedHashMap<>(value.details());
        return json;
    }

    private static SpeechAuditEvent decodeAuditEvent(AuditEventJson json) {
        return new SpeechAuditEvent(UUID.fromString(json.eventId), Instant.parse(json.occurredAt),
                decodeActor(json.actor), decodeScope(json.scope), json.action, json.targetId, json.details);
    }

    private static ReviewProvenanceJson encode(SpeechReviewProvenance value) {
        ReviewProvenanceJson json = new ReviewProvenanceJson();
        json.reviewer = encode(value.reviewer());
        json.scope = encode(value.scope());
        json.reviewedAt = value.reviewedAt().toString();
        json.reason = value.reason().orElse(null);
        return json;
    }

    private static SpeechReviewProvenance decodeReviewProvenance(ReviewProvenanceJson json) {
        return new SpeechReviewProvenance(decodeActor(json.reviewer), decodeScope(json.scope),
                Instant.parse(json.reviewedAt), Optional.ofNullable(json.reason));
    }

    private static ActorJson encode(SpeechActorRef value) {
        ActorJson json = new ActorJson();
        json.type = value.type().name();
        json.provider = value.provider();
        json.subjectId = value.subjectId();
        return json;
    }

    private static SpeechActorRef decodeActor(ActorJson json) {
        return new SpeechActorRef(SpeechActorType.valueOf(json.type), json.provider, json.subjectId);
    }

    private static OwnerJson encode(WorldObjectOwner value) {
        OwnerJson json = new OwnerJson();
        json.kind = value.kind().name();
        json.playerId = value.playerId().map(UUID::toString).orElse(null);
        json.organizationId = value.organizationId().map(OrganizationId::value).orElse(null);
        return json;
    }

    private static WorldObjectOwner decodeOwner(OwnerJson json) {
        return new WorldObjectOwner(WorldObjectOwner.Kind.valueOf(json.kind),
                Optional.ofNullable(json.playerId).map(UUID::fromString),
                Optional.ofNullable(json.organizationId).map(OrganizationId::new));
    }

    private static ScopeJson encode(AuthorizationScope value) {
        ScopeJson json = new ScopeJson();
        if (value instanceof SpeechAuthorizationScope speech) {
            json.type = "SPEECH";
            json.speechKind = speech.scope().kind().name();
            json.organizationId = speech.scope().organizationId().map(OrganizationId::value).orElse(null);
        } else if (value instanceof StaticAudioAuthorizationScope audio) {
            json.type = "STATIC_AUDIO";
            json.ownerKind = audio.ownership().kind().name();
            json.playerId = audio.ownership().playerId().map(UUID::toString).orElse(null);
            json.organizationId = audio.ownership().organizationId().map(OrganizationId::value).orElse(null);
        } else if (value instanceof OrganizationAuthorizationScope organization) {
            json.type = "ORGANIZATION";
            json.organizationId = organization.organizationId().value();
        } else if (value instanceof WorldObjectAuthorizationScope object) {
            json.type = "WORLD_OBJECT";
            json.owner = encode(object.owner());
            json.objectId = object.objectId().value().toString();
        } else if (value == GlobalAuthorizationScope.INSTANCE) {
            json.type = "GLOBAL";
        } else {
            throw new IllegalArgumentException("unsupported authorization scope: " + value);
        }
        return json;
    }

    private static AuthorizationScope decodeScope(ScopeJson json) {
        return switch (json.type) {
            case "SPEECH" -> new SpeechAuthorizationScope(new SpeechScope(
                    SpeechScope.Kind.valueOf(json.speechKind),
                    Optional.ofNullable(json.organizationId).map(OrganizationId::new)));
            case "STATIC_AUDIO" -> new StaticAudioAuthorizationScope(new StaticAudioOwnership(
                    StaticAudioOwnership.Kind.valueOf(json.ownerKind),
                    Optional.ofNullable(json.playerId).map(UUID::fromString),
                    Optional.ofNullable(json.organizationId).map(OrganizationId::new)));
            case "ORGANIZATION" -> new OrganizationAuthorizationScope(new OrganizationId(json.organizationId));
            case "WORLD_OBJECT" -> new WorldObjectAuthorizationScope(
                    decodeOwner(json.owner), new WorldObjectId(UUID.fromString(json.objectId)));
            case "GLOBAL" -> GlobalAuthorizationScope.INSTANCE;
            default -> throw new IllegalArgumentException("unknown authorization scope type: " + json.type);
        };
    }

    private static final class SnapshotJson {
        int schemaVersion;
        long revision;
        String updatedAt;
        List<OrganizationJson> organizations;
        List<MembershipJson> memberships;
        List<GrantJson> grants;
        List<TransferJson> ownershipTransfers;
        CatalogJson catalog;
        PronunciationDictionaryJson pronunciationDictionary;
        List<AuditEventJson> auditEvents;
    }

    private static final class CatalogJson {
        int schemaVersion;
        int keyFormatVersion;
        long revision;
        String updatedAt;
        List<CatalogEntryJson> entries;
    }

    private static final class CatalogEntryJson {
        String keyId;
        String voiceProfile;
        String locale;
        String semanticId;
        int pronunciationRevision;
        int synthesisProfileRevision;
        String absAudioAssetId;
        String contentHash;
        String granularity;
        String status;
        String origin;
        String manualProductionStatus;
        String createdAt;
        Map<String, String> metadata;
        ReviewProvenanceJson reviewProvenance;
    }

    private static final class PronunciationDictionaryJson {
        int schemaVersion;
        long revision;
        String updatedAt;
        List<PronunciationEntryJson> entries;
    }

    private static final class PronunciationEntryJson {
        String semanticId;
        String locale;
        String displayText;
        String reading;
        String strategy;
        String providerNotation;
        Map<String, Object> providerOverrides;
        int revision;
        String reviewStatus;
        ReviewProvenanceJson reviewProvenance;
    }

    private static final class ReviewProvenanceJson {
        ActorJson reviewer;
        ScopeJson scope;
        String reviewedAt;
        String reason;
    }

    private static final class OrganizationJson {
        String id;
        String displayName;
        String status;
    }

    private static final class MembershipJson {
        String organizationId;
        String playerId;
        List<String> roles;
    }

    private static final class GrantJson {
        String grantId;
        ActorJson actor;
        ScopeJson scope;
        List<String> permissions;
        String createdAt;
        String expiresAt;
    }

    private static final class TransferJson {
        String requestId;
        String objectId;
        long expectedOwnershipRevision;
        OwnerJson source;
        OwnerJson target;
        ActorJson initiatedBy;
        String createdAt;
        String expiresAt;
        String status;
    }

    private static final class AuditEventJson {
        String eventId;
        String occurredAt;
        ActorJson actor;
        ScopeJson scope;
        String action;
        String targetId;
        Map<String, String> details;
    }

    private static final class ActorJson {
        String type;
        String provider;
        String subjectId;
    }

    private static final class OwnerJson {
        String kind;
        String playerId;
        String organizationId;
    }

    private static final class ScopeJson {
        String type;
        String speechKind;
        String ownerKind;
        String playerId;
        String organizationId;
        OwnerJson owner;
        String objectId;
    }
}
