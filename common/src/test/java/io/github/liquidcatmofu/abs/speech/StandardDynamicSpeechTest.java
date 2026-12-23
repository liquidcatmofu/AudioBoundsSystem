package io.github.liquidcatmofu.abs.speech;

import io.github.liquidcatmofu.abs.authorization.AuthorizationFeatureUnavailableException;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuthorizationServiceRegistry;
import io.github.liquidcatmofu.abs.authorization.SpeechScope;
import io.github.liquidcatmofu.abs.config.WorldOwnershipConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StandardDynamicSpeechTest {
    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000701");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000702");

    @TempDir
    Path world;

    @BeforeEach
    void setUp() throws Exception {
        SpeechAuthorizationServiceRegistry.get().ifPresent(SpeechAuthorizationServiceRegistry::clear);
        WorldOwnershipConfig.reset();
        SpeechCatalog.resetForTests(CLOCK);
        PronunciationDictionary.resetForTests(CLOCK);
        SpeechCatalog.init(world);
        PronunciationDictionary.init(world);
    }

    @AfterEach
    void tearDown() {
        SpeechAuthorizationServiceRegistry.get().ifPresent(SpeechAuthorizationServiceRegistry::clear);
        WorldOwnershipConfig.reset();
        ManagementState.resetForTests(Clock.systemUTC());
    }

    private void allowEditOthers(boolean value) throws IOException {
        Path file = world.resolve("serverconfig").resolve(WorldOwnershipConfig.FILE_NAME);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "[editing]\nallow_edit_others = " + value + "\n");
        WorldOwnershipConfig.load(world);
    }

    private static PronunciationEntry pronunciation(String reading, int revision, ReviewStatus status) {
        return new PronunciationEntry("public:station.central", Locale.JAPAN, "中央",
                reading, PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of("accent", 1),
                revision, status);
    }

    private static SpeechCatalogEntry catalogEntry(String semanticId, int pronunciationRevision,
                                                   SpeechAssetStatus status) {
        String hash = "a".repeat(64);
        return new SpeechCatalogEntry(
                new SpeechAssetKey(new VoiceProfileId("default"), Locale.JAPAN, semanticId,
                        pronunciationRevision, 1),
                "abs-speech:sha256:" + hash, hash, SpeechGranularity.PHRASE, status,
                SpeechAssetOrigin.MANUAL_IMPORT, Optional.empty(), NOW, Map.of());
    }

    @Test
    void newPronunciationRegistrationIsImmediatelyUsableAndKeepsTrustedRegistrant() throws Exception {
        allowEditOthers(false);
        SpeechActorRef owner = SpeechActorRef.player(OWNER);
        SpeechActorRef other = SpeechActorRef.player(OTHER);

        PronunciationDictionary.edit(pronunciation("ちゅうおう", 1, ReviewStatus.UNREVIEWED),
                owner, false, Optional.empty(), Optional.empty(), Optional.empty(), NOW);
        assertEquals(ReviewStatus.APPROVED, PronunciationDictionary.snapshot()
                .find("public:station.central", Locale.JAPAN).orElseThrow().reviewStatus());

        // Repository-level edit by the original registrant remains usable, and the addon's
        // review management stays unavailable.
        PronunciationDictionary.edit(pronunciation("ちゅうおう2", 2, ReviewStatus.REJECTED),
                owner, false, Optional.empty(), Optional.empty(), Optional.empty(), NOW);
        assertEquals(ReviewStatus.APPROVED, PronunciationDictionary.snapshot()
                .find("public:station.central", Locale.JAPAN).orElseThrow().reviewStatus());

        assertThrows(SecurityException.class, () -> PronunciationDictionary.edit(
                pronunciation("ほか", 3, ReviewStatus.UNREVIEWED),
                other, false, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
        AuthorizationFeatureUnavailableException unavailable = assertThrows(
                AuthorizationFeatureUnavailableException.class,
                () -> PronunciationDictionary.submit("public:station.central", Locale.JAPAN,
                        owner, false, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
        assertEquals("REVIEW_WORKFLOW_UNAVAILABLE", unavailable.code());
        assertEquals(ReviewStatus.APPROVED, PronunciationDictionary.snapshot()
                .find("public:station.central", Locale.JAPAN).orElseThrow().reviewStatus());

        // New registration by any authenticated player is allowed even when editing others is off.
        PronunciationDictionary.edit(new PronunciationEntry("public:station.other", Locale.JAPAN,
                        "他の駅", "ほかのえき", PronunciationStrategy.PHRASE_DICTIONARY, "", Map.of(),
                1, ReviewStatus.NEEDS_REVIEW),
                other, false, Optional.empty(), Optional.empty(), Optional.empty(), NOW);
        assertEquals(ReviewStatus.APPROVED, PronunciationDictionary.snapshot()
                .find("public:station.other", Locale.JAPAN).orElseThrow().reviewStatus());

        // Another player's edit does not replace the original registrant when collaboration is enabled.
        allowEditOthers(true);
        PronunciationDictionary.edit(pronunciation("ちゅうおう3", 3, ReviewStatus.UNREVIEWED),
                other, false, Optional.empty(), Optional.empty(), Optional.empty(), NOW);
        assertEquals(ReviewStatus.APPROVED, PronunciationDictionary.snapshot()
                .find("public:station.central", Locale.JAPAN).orElseThrow().reviewStatus());
        allowEditOthers(false);
        assertThrows(SecurityException.class, () -> PronunciationDictionary.edit(
                pronunciation("ちゅうおう4", 4, ReviewStatus.UNREVIEWED),
                other, false, Optional.empty(), Optional.empty(), Optional.empty(), NOW));
    }

    @Test
    void existingUnapprovedPronunciationStatusIsNotAutoApproved() throws Exception {
        allowEditOthers(true);
        PronunciationDictionary.upsert(pronunciation("ちゅうおう", 1, ReviewStatus.REJECTED));
        PronunciationDictionary.edit(pronunciation("ちゅうおう-new", 2, ReviewStatus.UNREVIEWED),
                SpeechActorRef.player(OWNER), false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW);
        assertEquals(ReviewStatus.REJECTED, PronunciationDictionary.snapshot()
                .find("public:station.central", Locale.JAPAN).orElseThrow().reviewStatus());
    }

    @Test
    void newCatalogRegistrationBecomesAvailableWhileExistingStatusesRemainUntouched() throws Exception {
        allowEditOthers(true);
        SpeechActorRef owner = SpeechActorRef.player(OWNER);
        SpeechCatalogEntry fresh = catalogEntry("public:station.fresh", 1, SpeechAssetStatus.NEEDS_REVIEW);
        SpeechCatalog.register(fresh, owner, false, Optional.empty(), Optional.empty(),
                Optional.empty(), NOW);
        assertEquals(SpeechAssetStatus.AVAILABLE, SpeechCatalog.snapshot()
                .find(fresh.key()).orElseThrow().status());
        assertNotNull(ManagementState.snapshot().auditEvents().stream()
                .filter(event -> event.action().equals("catalog.register")
                        && event.targetId().equals(fresh.persistenceId())
                        && event.actor().equals(owner))
                .findFirst().orElse(null));

        SpeechCatalogEntry existing = catalogEntry("public:station.existing", 1,
                SpeechAssetStatus.NEEDS_REVIEW);
        SpeechCatalogSnapshot beforeSeed = SpeechCatalog.snapshot();
        SpeechCatalogSnapshot seeded = new SpeechCatalogSnapshot(beforeSeed.schemaVersion(),
                beforeSeed.keyFormatVersion(), beforeSeed.revision() + 1, NOW, List.of(existing));
        io.github.liquidcatmofu.abs.authorization.ManagementState.transact(
                new SpeechActorRef(io.github.liquidcatmofu.abs.authorization.SpeechActorType.SYSTEM,
                        "abs", "test-seed"),
                io.github.liquidcatmofu.abs.authorization.GlobalAuthorizationScope.INSTANCE,
                "test.seed", "catalog", Map.of(), content -> content.withCatalog(seeded));
        AuthorizationFeatureUnavailableException unavailable = assertThrows(
                AuthorizationFeatureUnavailableException.class,
                () -> SpeechCatalog.review(existing.persistenceId(),
                        SpeechCatalog.reviewGeneration(existing, ManagementState.snapshot().auditEvents()),
                        SpeechAssetStatus.APPROVED, owner, false, Optional.empty(),
                        Optional.empty(), Optional.empty(), NOW));
        assertEquals("REVIEW_WORKFLOW_UNAVAILABLE", unavailable.code());
        assertEquals(SpeechAssetStatus.NEEDS_REVIEW, SpeechCatalog.snapshot()
                .find(existing.key()).orElseThrow().status());
    }

}
