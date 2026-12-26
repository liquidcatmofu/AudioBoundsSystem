package io.github.liquidcatmofu.abs.speech;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.liquidcatmofu.abs.authorization.AuthorizationGrant;
import io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.ManagementStateContent;
import io.github.liquidcatmofu.abs.authorization.ManagementStateSnapshot;
import io.github.liquidcatmofu.abs.authorization.ManagementStateStore;
import io.github.liquidcatmofu.abs.authorization.Organization;
import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationMembership;
import io.github.liquidcatmofu.abs.authorization.OrganizationRole;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationScope;
import io.github.liquidcatmofu.abs.authorization.SpeechPermission;
import io.github.liquidcatmofu.abs.authorization.SpeechScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnknownFieldPreservationTest {
    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final OrganizationId ORG = new OrganizationId("company_a");
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000901");
    private static final SpeechActorRef ACTOR = SpeechActorRef.player(PLAYER);
    private static final String HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @TempDir
    Path world;

    @Test
    void preservesUnknownFieldsWithoutRestoringRemovedReviewProvenanceOrOverrides()
            throws IOException {
        ManagementStateStore store = ManagementStateStore.open(world, CLOCK);
        SpeechReviewProvenance catalogProvenance = new SpeechReviewProvenance(
                ACTOR, GlobalAuthorizationScope.INSTANCE, NOW, Optional.of("catalog reviewed"));
        SpeechReviewProvenance pronunciationProvenance = new SpeechReviewProvenance(
                ACTOR, GlobalAuthorizationScope.INSTANCE, NOW, Optional.of("pronunciation reviewed"));
        SpeechCatalogEntry catalogEntry = new SpeechCatalogEntry(
                new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN,
                        "public:station:1", 1, 1),
                "abs-speech:sha256:" + HASH, HASH, SpeechGranularity.FULL_UTTERANCE,
                SpeechAssetStatus.APPROVED, SpeechAssetOrigin.MANUAL_IMPORT, Optional.empty(), NOW,
                Map.of("provider", "v1"), Optional.of(catalogProvenance));
        PronunciationEntry pronunciationEntry = new PronunciationEntry(
                "public:station:1", Locale.JAPAN, "Nihonbashi", "nihonbashi",
                PronunciationStrategy.PHRASE_DICTIONARY, "nihonbashi",
                Map.of("accent", 1, "legacy", "remove"), 1, ReviewStatus.APPROVED,
                Optional.of(pronunciationProvenance));
        store.transact(ACTOR, GlobalAuthorizationScope.INSTANCE, "test.seed", "station:1", Map.of(),
                content -> new ManagementStateContent(
                        List.of(new Organization(ORG, "Company A", OrganizationStatus.ACTIVE)),
                        List.of(new OrganizationMembership(ORG, PLAYER, Set.of(OrganizationRole.EDITOR))),
                        List.of(new AuthorizationGrant(UUID.randomUUID(), ACTOR,
                                new SpeechAuthorizationScope(SpeechScope.organization(ORG)),
                                Set.of(SpeechPermission.PRONUNCIATION_EDIT), NOW,
                                Optional.of(NOW.plusSeconds(600)))),
                        List.of(),
                        new SpeechCatalogSnapshot(1, 1, 1, NOW, List.of(catalogEntry)),
                        new PronunciationDictionarySnapshot(1, 1, NOW, List.of(pronunciationEntry))));

        Path file = store.snapshotPath();
        JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                .getAsJsonObject();
        JsonObject futureTop = new JsonObject();
        futureTop.addProperty("flag", true);
        root.add("futureTop", futureTop);
        JsonObject organization = firstObject(root, "organizations");
        organization.addProperty("futureOrganizationField", "keep-org");
        JsonObject grant = firstObject(root, "grants");
        grant.addProperty("futureGrantField", 42);
        grant.getAsJsonObject("scope").addProperty("futureScopeField", "keep-scope");
        JsonObject catalog = root.getAsJsonObject("catalog");
        JsonObject catalogItem = firstObject(catalog, "entries");
        catalogItem.addProperty("futureCatalogField", "keep-catalog");
        catalogItem.getAsJsonObject("reviewProvenance")
                .addProperty("futureRemovedProvenanceField", "removed-with-provenance");
        JsonObject dictionary = root.getAsJsonObject("pronunciationDictionary");
        JsonObject pronunciationItem = firstObject(dictionary, "entries");
        pronunciationItem.addProperty("futurePronunciationField", "keep-pronunciation");
        pronunciationItem.getAsJsonObject("reviewProvenance")
                .addProperty("futureProvenanceField", 7);
        firstObject(root, "auditEvents").addProperty("futureAuditField", "keep-audit");
        Files.writeString(file, GSON.toJson(root), StandardCharsets.UTF_8);

        ManagementStateStore reopened = ManagementStateStore.open(world, CLOCK);
        reopened.transact(ACTOR, GlobalAuthorizationScope.INSTANCE, "test.update", "station:1",
                Map.of(), content -> {
                    SpeechCatalogEntry oldCatalog = content.catalog().entries().get(0);
                    SpeechCatalogEntry newCatalog = new SpeechCatalogEntry(
                            oldCatalog.key(), oldCatalog.absAudioAssetId(), oldCatalog.contentHash(),
                            oldCatalog.granularity(), oldCatalog.status(), oldCatalog.origin(),
                            oldCatalog.manualProductionStatus(), oldCatalog.createdAt(),
                            oldCatalog.metadata(), Optional.empty());
                    PronunciationEntry oldPronunciation = content.pronunciationDictionary().entries().get(0);
                    PronunciationEntry newPronunciation = new PronunciationEntry(
                            oldPronunciation.semanticId(), oldPronunciation.locale(),
                            oldPronunciation.displayText(), oldPronunciation.reading(),
                            oldPronunciation.strategy(), oldPronunciation.providerNotation(),
                            Map.of("accent", 2), oldPronunciation.revision() + 1,
                            oldPronunciation.reviewStatus(), oldPronunciation.reviewProvenance());
                    return new ManagementStateContent(
                            content.organizations(), content.memberships(), content.grants(),
                            content.ownershipTransfers(),
                            new SpeechCatalogSnapshot(content.catalog().schemaVersion(),
                                    content.catalog().keyFormatVersion(),
                                    content.catalog().revision() + 1, NOW, List.of(newCatalog)),
                            new PronunciationDictionarySnapshot(
                                    content.pronunciationDictionary().schemaVersion(),
                                    content.pronunciationDictionary().revision() + 1, NOW,
                                    List.of(newPronunciation)));
                });

        ManagementStateSnapshot reopenedSnapshot = ManagementStateStore.open(world, CLOCK).snapshot();
        assertTrue(reopenedSnapshot.content().catalog().entries().get(0).reviewProvenance().isEmpty());
        PronunciationEntry storedPronunciation =
                reopenedSnapshot.content().pronunciationDictionary().entries().get(0);
        assertEquals(Set.of("accent"), storedPronunciation.providerOverrides().keySet());
        assertEquals(2, ((Number) storedPronunciation.providerOverrides().get("accent")).intValue());
        assertFalse(storedPronunciation.providerOverrides().containsKey("legacy"));
        assertTrue(storedPronunciation.reviewProvenance().isPresent());

        JsonObject saved = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertEquals("true", saved.getAsJsonObject("futureTop").get("flag").toString());
        assertEquals("keep-org", firstObject(saved, "organizations")
                .get("futureOrganizationField").getAsString());
        JsonObject savedGrant = firstObject(saved, "grants");
        assertEquals(42, savedGrant.get("futureGrantField").getAsInt());
        assertEquals("keep-scope", savedGrant.getAsJsonObject("scope")
                .get("futureScopeField").getAsString());
        JsonObject savedCatalog = firstObject(saved.getAsJsonObject("catalog"), "entries");
        assertEquals("keep-catalog", savedCatalog.get("futureCatalogField").getAsString());
        assertFalse(savedCatalog.has("reviewProvenance"));
        assertFalse(savedCatalog.has("futureRemovedProvenanceField"));
        JsonObject savedPronunciation = firstObject(
                saved.getAsJsonObject("pronunciationDictionary"), "entries");
        assertEquals("keep-pronunciation", savedPronunciation.get("futurePronunciationField").getAsString());
        assertEquals(7, savedPronunciation.getAsJsonObject("reviewProvenance")
                .get("futureProvenanceField").getAsInt());
        JsonObject savedOverrides = savedPronunciation.getAsJsonObject("providerOverrides");
        assertEquals(Set.of("accent"), savedOverrides.keySet());
        assertEquals(2, savedOverrides.get("accent").getAsInt());
        assertFalse(savedOverrides.has("legacy"));
        assertEquals("keep-audit", firstObject(saved, "auditEvents")
                .get("futureAuditField").getAsString());
    }

    private static JsonObject firstObject(JsonObject parent, String arrayName) {
        JsonArray array = parent.getAsJsonArray(arrayName);
        return array.get(0).getAsJsonObject();
    }
}
