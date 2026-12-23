package io.github.liquidcatmofu.abs.authorization;
import io.github.liquidcatmofu.abs.permissions.PermissionsAuthorizationService;

import io.github.liquidcatmofu.abs.speech.SpeechCatalogSnapshot;
import io.github.liquidcatmofu.authorization.api.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ManagementStateAuthorizationAdapterTest {
    @TempDir Path directory;
    private final SpeechActorRef actor = SpeechActorRef.anonymous("test");

    @Test
    void mergesIntoLatestUnifiedStateRatherThanPreviouslyReadSnapshot() throws IOException {
        ManagementStateStore store = ManagementStateStore.open(directory);
        io.github.liquidcatmofu.abs.permissions.ManagementStateAuthorizationAdapter adapter = new io.github.liquidcatmofu.abs.permissions.ManagementStateAuthorizationAdapter(store::snapshot,
                (who, scope, action, target, details, mutation) -> {
                    store.transact(actor, GlobalAuthorizationScope.INSTANCE, "catalog.changed", "catalog", Map.of(),
                            content -> new ManagementStateContent(content.organizations(), content.memberships(),
                                    content.grants(), content.ownershipTransfers(),
                                    new SpeechCatalogSnapshot(1, 1, 1, Instant.EPOCH, List.of()),
                                    content.pronunciationDictionary()));
                    return store.transact(who, scope, action, target, details, mutation);
                });
        assertEquals(0, adapter.snapshot().revision());
        adapter.transact(new AuditContext(actor, AuthorizationMappings.scope(GlobalAuthorizationScope.INSTANCE), "organization.created", "metro_a", Map.of()),
                latest -> new AuthorizationContent(List.of(new Organization(new OrganizationId("metro_a"),
                        "Metro A", OrganizationStatus.ACTIVE)), latest.memberships(), latest.grants()));
        assertEquals(1, store.snapshot().content().catalog().revision());
        assertEquals(2, store.snapshot().revision());
        assertEquals(2, store.snapshot().auditEvents().size());
        assertEquals(store.snapshot(), ManagementStateStore.open(directory).snapshot());
    }

    @Test
    void rejectedMutationPreservesMemoryDiskAuditAndPreviousGeneration() throws IOException {
        ManagementStateStore store = ManagementStateStore.open(directory);
        io.github.liquidcatmofu.abs.permissions.ManagementStateAuthorizationAdapter adapter = new io.github.liquidcatmofu.abs.permissions.ManagementStateAuthorizationAdapter(store::snapshot, store::transact);
        adapter.transact(new AuditContext(actor, AuthorizationMappings.scope(GlobalAuthorizationScope.INSTANCE), "organization.created", "metro_a", Map.of()),
                latest -> new AuthorizationContent(List.of(new Organization(new OrganizationId("metro_a"),
                        "Metro A", OrganizationStatus.ACTIVE)), latest.memberships(), latest.grants()));
        ManagementStateSnapshot before = store.snapshot();
        byte[] disk = java.nio.file.Files.readAllBytes(store.snapshotPath());
        assertThrows(SecurityException.class, () -> adapter.transact(new AuditContext(actor, AuthorizationMappings.scope(GlobalAuthorizationScope.INSTANCE),
                "denied", "metro_a", Map.of()), latest -> { throw new SecurityException("revoked"); }));
        assertSame(before, store.snapshot());
        assertArrayEquals(disk, java.nio.file.Files.readAllBytes(store.snapshotPath()));
        assertFalse(java.nio.file.Files.exists(store.previousPath()));
    }

    @Test
    void persistenceFailurePreservesCommittedStateAndCurrentFile() throws IOException {
        ManagementStateStore store = ManagementStateStore.open(directory);
        io.github.liquidcatmofu.abs.permissions.ManagementStateAuthorizationAdapter adapter = new io.github.liquidcatmofu.abs.permissions.ManagementStateAuthorizationAdapter(store::snapshot, store::transact);
        AuditContext audit = new AuditContext(actor, AuthorizationMappings.scope(GlobalAuthorizationScope.INSTANCE), "organization.created", "metro_a", Map.of());
        adapter.transact(audit, latest -> latest.withOrganizations(List.of(new Organization(new OrganizationId("metro_a"), "A", OrganizationStatus.ACTIVE))));
        ManagementStateSnapshot before = store.snapshot();
        byte[] current = java.nio.file.Files.readAllBytes(store.snapshotPath());
        java.nio.file.Files.createDirectories(store.previousPath());
        java.nio.file.Files.writeString(store.previousPath().resolve("block-replacement"), "keep");
        assertThrows(IOException.class, () -> adapter.transact(audit, latest -> latest.withOrganizations(List.of(
                new Organization(new OrganizationId("metro_a"), "A", OrganizationStatus.ACTIVE),
                new Organization(new OrganizationId("metro_b"), "B", OrganizationStatus.ACTIVE)))));
        assertSame(before, store.snapshot());
        assertArrayEquals(current, java.nio.file.Files.readAllBytes(store.snapshotPath()));
    }

    @Test
    void genericPermissionWithoutLegacyEncodingIsRejectedBeforeCommit() throws IOException {
        ManagementStateStore store = ManagementStateStore.open(directory);
        io.github.liquidcatmofu.abs.permissions.ManagementStateAuthorizationAdapter adapter = new io.github.liquidcatmofu.abs.permissions.ManagementStateAuthorizationAdapter(store::snapshot, store::transact);
        ManagementStateSnapshot before = store.snapshot();
        Grant grant = new Grant(java.util.UUID.randomUUID(), actor, AuthorizationMappings.scope(GlobalAuthorizationScope.INSTANCE),
                java.util.Set.of(new PermissionId("other_mod", "write")), Instant.EPOCH, java.util.Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> adapter.transact(new AuditContext(actor,
                AuthorizationMappings.scope(GlobalAuthorizationScope.INSTANCE), "grant.created", "test", Map.of()),
                latest -> latest.withGrants(List.of(grant))));
        assertSame(before, store.snapshot());
        assertFalse(java.nio.file.Files.exists(store.snapshotPath()));
    }
}
