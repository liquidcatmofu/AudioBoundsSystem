package io.github.liquidcatmofu.abs.authorization;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import io.github.liquidcatmofu.abs.speech.PronunciationEntry;
import io.github.liquidcatmofu.abs.speech.PronunciationStrategy;
import io.github.liquidcatmofu.abs.speech.ReviewStatus;
import io.github.liquidcatmofu.abs.speech.SpeechAssetKey;
import io.github.liquidcatmofu.abs.speech.SpeechAssetOrigin;
import io.github.liquidcatmofu.abs.speech.SpeechAssetStatus;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogEntry;
import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import io.github.liquidcatmofu.abs.speech.SpeechGranularity;
import io.github.liquidcatmofu.abs.speech.SpeechReviewProvenance;
import io.github.liquidcatmofu.abs.speech.VoiceProfileId;
import io.github.liquidcatmofu.abs.speech.PronunciationDictionarySnapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManagementStateStoreTest {
    private static final Instant NOW = Instant.parse("2026-08-04T01:02:03Z");
    private static final OrganizationId ORGANIZATION_ID = new OrganizationId("metro_a");
    private static final SpeechActorRef ACTOR = SpeechActorRef.player(
            UUID.fromString("99cb5037-9a78-4569-bc77-b3dc1c394952"));

    @TempDir
    Path temporaryDirectory;

    @Test
    void commitsStateAndAuditAsOneReopenableSnapshot() throws IOException {
        ManagementStateStore store = open();
        Organization organization = new Organization(ORGANIZATION_ID, "メトロA", OrganizationStatus.ACTIVE);

        ManagementStateSnapshot committed = store.transact(ACTOR, GlobalAuthorizationScope.INSTANCE,
                "organization.create", ORGANIZATION_ID.value(), Map.of("displayName", "メトロA"),
                content -> new ManagementStateContent(List.of(organization), content.memberships(),
                        content.grants(), content.ownershipTransfers(), content.catalog(),
                        content.pronunciationDictionary()));

        assertEquals(1, committed.revision());
        assertEquals(List.of(organization), committed.content().organizations());
        assertEquals(1, committed.auditEvents().size());
        assertEquals("organization.create", committed.auditEvents().get(0).action());
        assertTrue(Files.exists(store.snapshotPath()));

        ManagementStateStore reopened = open();
        assertEquals(committed, reopened.snapshot());
    }

    @Test
    void retainsPreviousCommittedGeneration() throws IOException {
        ManagementStateStore store = open();
        Organization active = new Organization(ORGANIZATION_ID, "Metro A", OrganizationStatus.ACTIVE);
        commitOrganizations(store, List.of(active), "organization.create");
        commitOrganizations(store,
                List.of(new Organization(ORGANIZATION_ID, "Metro A", OrganizationStatus.ARCHIVED)),
                "organization.archive");

        assertTrue(Files.exists(store.previousPath()));
        JsonObject previous = JsonParser.parseString(Files.readString(store.previousPath())).getAsJsonObject();
        JsonObject current = JsonParser.parseString(Files.readString(store.snapshotPath())).getAsJsonObject();
        assertEquals(1, previous.get("revision").getAsLong());
        assertEquals(2, current.get("revision").getAsLong());
    }

    @Test
    void rejectsOrganizationDeletionAndTombstoneReuseWithoutWriting() throws IOException {
        ManagementStateStore store = open();
        Organization tombstoned = new Organization(ORGANIZATION_ID, "Metro A", OrganizationStatus.TOMBSTONED);
        commitOrganizations(store, List.of(tombstoned), "organization.tombstone");

        assertThrows(IllegalArgumentException.class, () -> commitOrganizations(
                store, List.of(), "organization.delete"));
        assertThrows(IllegalArgumentException.class, () -> commitOrganizations(store,
                List.of(new Organization(ORGANIZATION_ID, "Reused", OrganizationStatus.ACTIVE)),
                "organization.reuse"));
        assertEquals(1, store.snapshot().revision());
    }

    @Test
    void rejectsNoOpTransactionSoAuditCannotClaimAnUncommittedChange() throws IOException {
        ManagementStateStore store = open();

        assertThrows(IllegalArgumentException.class, () -> store.transact(
                ACTOR, GlobalAuthorizationScope.INSTANCE, "noop", "none", Map.of(), content -> content));

        assertFalse(Files.exists(store.snapshotPath()));
        assertTrue(store.snapshot().auditEvents().isEmpty());
    }

    @Test
    void roundTripsMembershipGrantTransferAndEveryScopeShape() throws IOException {
        ManagementStateStore store = open();
        UUID playerId = UUID.randomUUID();
        Organization organization = new Organization(ORGANIZATION_ID, "Metro A", OrganizationStatus.ACTIVE);
        commitOrganizations(store, List.of(organization), "organization.create");

        List<AuthorizationScope> scopes = List.of(
                new SpeechAuthorizationScope(SpeechScope.publicScope()),
                new SpeechAuthorizationScope(SpeechScope.organization(ORGANIZATION_ID)),
                new StaticAudioAuthorizationScope(StaticAudioOwnership.personal(playerId)),
                new OrganizationAuthorizationScope(ORGANIZATION_ID),
                new WorldObjectAuthorizationScope(WorldObjectOwner.organization(ORGANIZATION_ID),
                        WorldObjectId.create()),
                GlobalAuthorizationScope.INSTANCE);
        List<AuthorizationGrant> grants = new ArrayList<>();
        for (AuthorizationScope scope : scopes) {
            grants.add(new AuthorizationGrant(UUID.randomUUID(), ACTOR, scope,
                    Set.of(SpeechPermission.SPEECH_VIEW), NOW, Optional.of(NOW.plusSeconds(300))));
        }
        OrganizationMembership membership = new OrganizationMembership(
                ORGANIZATION_ID, playerId, Set.of(OrganizationRole.REVIEWER, OrganizationRole.BUILDER));
        OwnershipTransferRequest transfer = new OwnershipTransferRequest(
                UUID.randomUUID(), WorldObjectId.create(), 4,
                WorldObjectOwner.personal(playerId), WorldObjectOwner.organization(ORGANIZATION_ID),
                ACTOR, NOW, NOW.plusSeconds(600), OwnershipTransferStatus.PENDING);

        store.transact(ACTOR, new OrganizationAuthorizationScope(ORGANIZATION_ID),
                "authorization.bootstrap", ORGANIZATION_ID.value(), Map.of("reason", "test"),
                content -> new ManagementStateContent(content.organizations(), List.of(membership),
                        grants, List.of(transfer), content.catalog(), content.pronunciationDictionary()));

        ManagementStateSnapshot reopened = open().snapshot();
        assertEquals(Set.copyOf(scopes), reopened.content().grants().stream()
                .map(AuthorizationGrant::scope).collect(java.util.stream.Collectors.toSet()));
        assertEquals(List.of(membership), reopened.content().memberships());
        assertEquals(List.of(transfer), reopened.content().ownershipTransfers());
    }

    @Test
    void roundTripsReviewProvenanceOnCatalogAndPronunciation() throws IOException {
        ManagementStateStore store = open();
        SpeechReviewProvenance provenance = new SpeechReviewProvenance(
                ACTOR, GlobalAuthorizationScope.INSTANCE, NOW, Optional.of("駅名を現地資料で確認"));
        SpeechAssetKey key = new SpeechAssetKey(new VoiceProfileId("default"), java.util.Locale.JAPAN,
                "public:station:1", 1, 1);
        String hash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        SpeechCatalogEntry catalogEntry = new SpeechCatalogEntry(key, "abs-speech:sha256:" + hash, hash,
                SpeechGranularity.FULL_UTTERANCE, SpeechAssetStatus.APPROVED, SpeechAssetOrigin.MANUAL_IMPORT,
                Optional.empty(), NOW, Map.of(), Optional.of(provenance));
        PronunciationEntry pronunciationEntry = new PronunciationEntry("public:station:1", java.util.Locale.JAPAN,
                "駅", "えき", PronunciationStrategy.PROVIDER_DEFAULT, "eki", Map.of(), 1,
                ReviewStatus.APPROVED, Optional.of(provenance));
        SpeechCatalogSnapshot catalog = new SpeechCatalogSnapshot(1, 1, 1, NOW, List.of(catalogEntry));
        PronunciationDictionarySnapshot dictionary = new PronunciationDictionarySnapshot(
                1, 1, NOW, List.of(pronunciationEntry));
        store.transact(ACTOR, GlobalAuthorizationScope.INSTANCE, "review.bootstrap", "station:1", Map.of(),
                content -> new ManagementStateContent(content.organizations(), content.memberships(),
                        content.grants(), content.ownershipTransfers(), catalog, dictionary));

        ManagementStateSnapshot reopened = open().snapshot();
        assertEquals(Optional.of(provenance), reopened.content().catalog().entries().get(0).reviewProvenance());
        assertEquals(Optional.of(provenance), reopened.content().pronunciationDictionary().entries().get(0)
                .reviewProvenance());
    }

    @Test
    void corruptSnapshotFailsClosed() throws IOException {
        Path speechDirectory = temporaryDirectory.resolve("abs_speech");
        Files.createDirectories(speechDirectory);
        Files.writeString(speechDirectory.resolve("management-state.json"), "{\"schemaVersion\":1}");

        assertThrows(IOException.class, this::open);
    }

    private ManagementStateStore open() throws IOException {
        return ManagementStateStore.open(temporaryDirectory, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static void commitOrganizations(ManagementStateStore store,
                                            List<Organization> organizations,
                                            String action) throws IOException {
        store.transact(ACTOR, GlobalAuthorizationScope.INSTANCE, action, ORGANIZATION_ID.value(), Map.of(),
                content -> new ManagementStateContent(organizations, content.memberships(),
                        content.grants(), content.ownershipTransfers(), content.catalog(),
                        content.pronunciationDictionary()));
    }
}
