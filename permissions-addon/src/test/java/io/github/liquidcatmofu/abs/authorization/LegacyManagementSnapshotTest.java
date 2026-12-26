package io.github.liquidcatmofu.abs.authorization;
import io.github.liquidcatmofu.abs.permissions.PermissionsAuthorizationService;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Frozen fixture in the v1 DTO format defined by unchanged ManagementStateStore at 2b7317b. */
class LegacyManagementSnapshotTest {
    @TempDir Path directory;

    @Test void serverUpgradePreservesRevisionAndCreatesOneConsistentBackup() throws Exception {
        Path current = directory.resolve("abs_speech/management-state.json");
        Files.createDirectories(current.getParent());
        try (var input = getClass().getResourceAsStream("/authorization/management-state-v1.json")) {
            Files.copy(Objects.requireNonNull(input), current);
        }
        byte[] original = Files.readAllBytes(current);
        try {
            ManagementState.open(directory);
            var upgraded = ManagementState.snapshot();
            assertEquals(2, upgraded.schemaVersion());
            assertTrue(upgraded.libraryChanges().isEmpty());
            assertEquals(1, upgraded.revision());
            assertArrayEquals(original, Files.readAllBytes(current.resolveSibling("management-state.previous.json")));
            ManagementState.open(directory);
            assertEquals(upgraded, ManagementState.snapshot());
            try (var backups = Files.list(directory.resolve("abs_pre_v2"))) {
                assertEquals(1, backups.count());
            }
        } finally {
            ManagementState.resetForTests(Clock.systemUTC());
        }
    }

    @Test void readsUpdatesAndReopensLegacyJsonWithEnumsGrantsTransfersAndPreviousBytesIntact() throws Exception {
        Path current = directory.resolve("abs_speech/management-state.json");
        Files.createDirectories(current.getParent());
        byte[] fixture;
        try (var input = getClass().getResourceAsStream("/authorization/management-state-v1.json")) {
            assertNotNull(input);
            fixture = input.readAllBytes();
        }
        Files.write(current, fixture);
        Files.createDirectories(directory.resolve("abs_library/old"));
        Files.writeString(directory.resolve("abs_library/old/meta.json"), "fixture");
        ManagementStateStore store = ManagementStateStore.open(directory);
        ManagementStateSnapshot before = store.snapshot();
        Instant now = Instant.parse("2026-12-07T00:00:00Z");
        PermissionsAuthorizationService authorization = new PermissionsAuthorizationService(store::snapshot, Duration.ofSeconds(30));
        SpeechActorRef integration = new SpeechActorRef(SpeechActorType.INTEGRATION, "train_mod", "announcer");
        assertTrue(authorization.check(authorization.issueHandle(integration,
                new SpeechAuthorizationScope(SpeechScope.organization(new OrganizationId("metro_a"))), now),
                SpeechPermission.SPEECH_SYNTHESIZE, now).allowed());
        io.github.liquidcatmofu.abs.permissions.OrganizationManagementService service = new io.github.liquidcatmofu.abs.permissions.OrganizationManagementService(authorization, store::snapshot, store::transact);
        service.setMembership(SpeechActorRef.player(UUID.randomUUID()), true, new OrganizationId("metro_a"),
                UUID.randomUUID(), Set.of(OrganizationRole.EDITOR, OrganizationRole.REVIEWER), now);
        assertEquals(2, store.snapshot().revision());
        assertEquals(before.content().grants(), store.snapshot().content().grants());
        assertEquals(before.content().ownershipTransfers(), store.snapshot().content().ownershipTransfers());
        assertEquals(before.content().catalog(), store.snapshot().content().catalog());
        assertEquals(before.content().pronunciationDictionary(), store.snapshot().content().pronunciationDictionary());
        assertArrayEquals(fixture, Files.readAllBytes(store.previousPath()));
        assertEquals(store.snapshot(), ManagementStateStore.open(directory).snapshot());
        var upgraded = JsonParser.parseString(Files.readString(current)).getAsJsonObject();
        assertEquals(1, before.schemaVersion());
        assertEquals(2, upgraded.get("schemaVersion").getAsInt());
        assertTrue(upgraded.getAsJsonArray("libraryChanges").isEmpty());
        assertEquals(before.auditEvents(), store.snapshot().auditEvents().subList(0, before.auditEvents().size()));
        try (var backups = Files.list(directory.resolve("abs_pre_v2"))) {
            var backup = backups.findFirst().orElseThrow();
            assertTrue(Files.exists(backup.resolve("COMPLETE")));
            assertArrayEquals(fixture, Files.readAllBytes(backup.resolve("abs_speech/management-state.json")));
            assertEquals("fixture", Files.readString(backup.resolve("abs_library/old/meta.json")));
        }
        OwnershipTransferRequest transfer = before.content().ownershipTransfers().get(0);
        WorldObjectIdentity restored = OwnershipTransferReconciler.reconcile(new WorldObjectIdentity(
                transfer.objectId(), transfer.source(), transfer.expectedOwnershipRevision()), before.content().ownershipTransfers());
        assertEquals(transfer.target(), restored.owner());
        assertEquals(1, restored.ownershipRevision());
    }
}
