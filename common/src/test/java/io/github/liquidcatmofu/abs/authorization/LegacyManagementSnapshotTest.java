package io.github.liquidcatmofu.abs.authorization;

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

    @Test void readsUpdatesAndReopensLegacyJsonWithEnumsGrantsTransfersAndPreviousBytesIntact() throws Exception {
        Path current = directory.resolve("abs_speech/management-state.json");
        Files.createDirectories(current.getParent());
        byte[] fixture;
        try (var input = getClass().getResourceAsStream("/authorization/management-state-v1.json")) {
            assertNotNull(input);
            fixture = input.readAllBytes();
        }
        Files.write(current, fixture);
        ManagementStateStore store = ManagementStateStore.open(directory);
        ManagementStateSnapshot before = store.snapshot();
        Instant now = Instant.parse("2026-12-07T00:00:00Z");
        DefaultSpeechAuthorizationService authorization = new DefaultSpeechAuthorizationService(store::snapshot, Duration.ofSeconds(30));
        SpeechActorRef integration = new SpeechActorRef(SpeechActorType.INTEGRATION, "train_mod", "announcer");
        assertTrue(authorization.check(authorization.issueHandle(integration,
                new SpeechAuthorizationScope(SpeechScope.organization(new OrganizationId("metro_a"))), now),
                SpeechPermission.SPEECH_SYNTHESIZE, now).allowed());
        OrganizationManagementService service = new OrganizationManagementService(authorization, store::snapshot, store::transact);
        service.setMembership(SpeechActorRef.player(UUID.randomUUID()), true, new OrganizationId("metro_a"),
                UUID.randomUUID(), Set.of(OrganizationRole.EDITOR, OrganizationRole.REVIEWER), now);
        assertEquals(2, store.snapshot().revision());
        assertEquals(before.content().grants(), store.snapshot().content().grants());
        assertEquals(before.content().ownershipTransfers(), store.snapshot().content().ownershipTransfers());
        assertEquals(before.content().catalog(), store.snapshot().content().catalog());
        assertEquals(before.content().pronunciationDictionary(), store.snapshot().content().pronunciationDictionary());
        assertArrayEquals(fixture, Files.readAllBytes(store.previousPath()));
        assertEquals(store.snapshot(), ManagementStateStore.open(directory).snapshot());
        assertEquals(JsonParser.parseString(new String(fixture, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject().keySet(),
                JsonParser.parseString(Files.readString(current)).getAsJsonObject().keySet());
        OwnershipTransferRequest transfer = before.content().ownershipTransfers().get(0);
        WorldObjectIdentity restored = OwnershipTransferReconciler.reconcile(new WorldObjectIdentity(
                transfer.objectId(), transfer.source(), transfer.expectedOwnershipRevision()), before.content().ownershipTransfers());
        assertEquals(transfer.target(), restored.owner());
        assertEquals(1, restored.ownershipRevision());
    }
}
