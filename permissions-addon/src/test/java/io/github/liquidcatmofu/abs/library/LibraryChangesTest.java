package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.*;
import io.github.liquidcatmofu.abs.permissions.PermissionsTestSupport;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static io.github.liquidcatmofu.abs.library.LibraryChange.Kind.*;
import static io.github.liquidcatmofu.abs.library.LibraryChanges.Stage.*;
import static io.github.liquidcatmofu.abs.library.FolderAccess.Permission.*;
import static org.junit.jupiter.api.Assertions.*;

class LibraryChangesTest {
    @TempDir Path world;
    private final UUID owner = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final UUID delegate = UUID.randomUUID();
    private final OrganizationId org = new OrganizationId("rail");
    private SpeechAuthorizationService service;
    private final Instant now = Instant.parse("2026-12-13T00:00:00Z");
    private final Duration ttl = Duration.ofHours(1);
    private LibraryFolder root;
    private String id;
    private OrganizationManagement organizations;
    private Path state;
    private Path meta;

    @BeforeEach void init() throws Exception {
        ManagementState.resetForTests(Clock.fixed(now, ZoneOffset.UTC));
        restart();
        service = PermissionsTestSupport.installDetailed();
        organizations = SpeechAuthorizationServiceRegistry.management().organizations();
        root = ABSLibrary.ensureRoot(owner, "Owner");
        id = root.id();
        meta = ABSLibrary.getRoot().resolve(id).resolve("meta.json");
        state = world.resolve("abs_speech/management-state.json");
    }

    @AfterEach void stop() {
        PermissionsTestSupport.clearRegistry();
        ManagementState.resetForTests(Clock.systemUTC());
    }

    private void restart() throws IOException {
        ABSLibrary.init(world);
        ManagementState.open(world);
        LibraryChanges.recover();
    }

    private LibraryAccess access(UUID player) { return new LibraryAccess(player, () -> false); }

    private LibraryChanges as(UUID player) {
        return as(player, now, stage -> {});
    }

    private LibraryChanges as(UUID player, Instant at, LibraryChanges.Checkpoint checkpoint) {
        return new LibraryChanges(access(player), key -> false, key -> "New",
                Clock.fixed(at, ZoneOffset.UTC), checkpoint);
    }

    private UUID signed() throws IOException {
        var request = as(owner).propose(id, 0, TRANSFER, other.toString(), ttl).request();
        as(other).approve(id, request);
        as(owner).approve(id, request);
        return request;
    }

    @Test void transferredRootKeepsReferencesAndIndependentChildren() throws Exception {
        var own = ABSLibrary.ensureRoot(other, "Other");
        var child = ABSLibrary.createSubFolder(root, "Child");
        String ref = LibraryRef.of(id, "audio", "tone");
        Files.writeString(meta.resolveSibling("audio/tone.json"), "{\"id\":\"tone\",\"displayName\":\"Sound\"}");
        var stale = access(owner).viewForRead();
        assertTrue(stale.readable(id));
        var request = signed();
        assertEquals(root, ABSLibrary.readFolder(id));
        as(owner).commit(id, request);
        assertFalse(stale.readable(id));
        restart();
        assertEquals("Sound", access(other).viewForRead().displayName(ref));
        assertEquals(child, ABSLibrary.readFolder(child.id()));
        assertNull(access(owner).viewForRead().visible(child.id()).parentId());
        var replacement = ABSLibrary.ensureRoot(owner, "Former");
        assertNotEquals(id, replacement.id());
        assertEquals(owner, replacement.ownerUuid());
        assertEquals(other, ABSLibrary.readFolder(id).ownerUuid());
        var sorted = List.of(id, own.id()).stream().sorted().toList();
        assertEquals(sorted.get(0), ABSLibrary.ensureRoot(other, "New").id());
        assertEquals(sorted, access(other).list().stream().map(LibraryFolder::id).toList());
    }

    @Test void existingCreatorUuidIsPreservedAndCompletedRollbackIsRejected() throws Exception {
        var legacyId = owner.toString();
        var existing = new LibraryFolder(legacyId, "Existing", null, owner, "Owner", null, 0, 0);
        Path directory = Files.createDirectory(ABSLibrary.getRoot().resolve(legacyId));
        Path file = directory.resolve("meta.json");
        LibraryFolderMetadata.write(file, existing);
        var op = new LibraryChanges(new LibraryAccess(delegate, () -> true), p -> true, p -> "New");
        op.overrideOwner(legacyId, 0, other, "test");
        restart();
        assertEquals(legacyId, ABSLibrary.ensureRoot(other, "New").id());
        assertEquals(root, ABSLibrary.ensureRoot(owner, "Owner"));
        LibraryFolderMetadata.write(file, existing);
        restart();
        assertFalse(access(owner).viewForRead().readable(legacyId));
        assertEquals(existing, ABSLibrary.readStored(legacyId));
        assertThrows(IOException.class, () -> ABSLibrary.ensureRoot(other, "Blocked"));
    }

    @Test void concurrentFirstAccessDoesNotAdoptSharedRoot() throws Exception {
        access(owner).configure(id, 0, 8, false, false);
        var pool = Executors.newFixedThreadPool(4);
        try {
            var results = new HashSet<String>();
            var calls = Collections.nCopies(12, (Callable<String>) () -> ABSLibrary.ensureRoot(other, "Other").id());
            for (var f : pool.invokeAll(calls)) results.add(f.get());
            assertEquals(1, results.size());
            assertFalse(results.contains(id));
            assertEquals(2, access(other).list().size());
        } finally {
            pool.shutdownNow();
        }
    }

    @ParameterizedTest @EnumSource(LibraryChanges.Stage.class)
    void durableBoundaryAndReplay(LibraryChanges.Stage fail) throws Exception {
        UUID request = signed();
        var view = access(owner).viewForRead();
        assertTrue(view.readable(id));
        var broken = as(owner, now, stage -> {
            if (stage == fail) throw new IOException("Injected at " + stage);
        });
        if (fail == BEFORE_DECISION) {
            assertThrows(IOException.class, () -> broken.commit(id, request));
            assertEquals(root, ABSLibrary.readFolder(id));
            assertEquals(3, ManagementStateStore.open(world).snapshot().auditEvents().size());
        } else {
            assertEquals(fail == AFTER_COMPLETION ? "COMPLETE" : "PENDING", broken.commit(id, request).status());
            assertFalse(view.readable(id));
            assertEquals(fail == AFTER_DECISION ? 0 : 1, ABSLibrary.readStored(id).revision());
            if (fail != AFTER_COMPLETION) {
                assertFalse(access(owner).viewForRead().readable(id));
                assertFalse(access(other).viewForRead().readable(id));
                assertThrows(IOException.class, () -> ABSLibrary.ensureRoot(delegate, "Blocked"));
                assertThrows(IOException.class, () -> ABSLibrary.createSubFolder(root, "Blocked"));
                assertThrows(IOException.class, () -> ABSLibrary.saveFolder(root));
            }
        }
        restart();
        if (fail == BEFORE_DECISION) {
            assertEquals(root, ABSLibrary.readFolder(id));
            assertThrows(LibraryAccess.Conflict.class, () -> as(owner, now.plus(ttl), s -> {}).commit(id, request));
        }
        assertEquals("COMPLETE", as(owner).commit(id, request).status());
        var committed = ManagementStateStore.open(world).snapshot();
        assertEquals(5, committed.auditEvents().size());
        assertEquals(1, ABSLibrary.readFolder(id).revision());
        assertEquals(other, ABSLibrary.readFolder(id).ownerUuid());
        restart();
        assertEquals("COMPLETE", as(owner).commit(id, request).status());
        assertEquals(committed, ManagementStateStore.open(world).snapshot());
        assertEquals(1, ABSLibrary.readFolder(id).revision());
    }

    @Test void pendingDivergenceIsFencedAndNeverOverwritten() throws Exception {
        var request = signed();
        as(owner, now, stage -> {
            if (stage == AFTER_DECISION) throw new IOException("crash");
        }).commit(id, request);
        LibraryFolderMetadata.write(meta, root.renamed("Diverged"));
        byte[] changed = Files.readAllBytes(meta);
        restart();
        assertEquals("PENDING", as(owner).inspect(id, request).status());
        assertFalse(access(owner).viewForRead().readable(id));
        assertArrayEquals(changed, Files.readAllBytes(meta));
        assertEquals(4, ManagementStateStore.open(world).snapshot().revision());
    }

    @Test void simultaneousDuplicateApprovalCommitsExactlyOnce() throws Exception {
        UUID request = as(owner).propose(id, 0, TRANSFER, other.toString(), ttl).request();
        var start = new CyclicBarrier(2);
        Callable<Boolean> sign = () -> {
            start.await(5, TimeUnit.SECONDS);
            try {
                as(owner).approve(id, request);
                return true;
            } catch (LibraryAccess.Conflict duplicate) {
                return false;
            }
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var outcomes = pool.invokeAll(List.of(sign, sign));
            assertNotEquals(outcomes.get(0).get(), outcomes.get(1).get());
        } finally {
            pool.shutdownNow();
        }
        restart();
        assertEquals(2, ManagementState.snapshot().auditEvents().size());
        assertEquals(root, ABSLibrary.readFolder(id));
    }

    @Test void duplicatesTimeoutAndCompetingDecisions() throws Exception {
        var first = as(owner).propose(id, 0, TRANSFER, other.toString(), ttl).request();
        as(owner).approve(id, first);
        restart();
        assertThrows(LibraryAccess.Conflict.class, () -> as(owner).approve(id, first));
        assertThrows(LibraryAccess.Conflict.class, () -> as(other, now.plus(ttl), s -> {}).approve(id, first));
        as(other).approve(id, first);
        var second = signed();
        as(owner).commit(id, first);
        assertThrows(LibraryAccess.Conflict.class, () -> as(owner).commit(id, second));
        assertEquals(1, ABSLibrary.readFolder(id).revision());
    }

    @Test void operatorRecoveryIsSeparateAndRequiresCurrentOpAndReason() throws Exception {
        var op = new LibraryChanges(new LibraryAccess(delegate, () -> true), p -> true, p -> "New");
        assertThrows(LibraryAccess.Denied.class, () -> as(delegate).overrideOwner(id, 0, other, "lost"));
        assertThrows(IllegalArgumentException.class, () -> op.overrideOwner(id, 0, other, " "));
        var result = op.overrideOwner(id, 0, other, "lost");
        assertFalse(result.ownerApproved());
        assertFalse(result.targetApproved());
        restart();
        var trail = ManagementState.snapshot().auditEvents();
        assertEquals(List.of("library.recover", "library.applied"), trail.stream().map(SpeechAuditEvent::action).toList());
        assertEquals("lost", trail.get(0).details().get("reason"));
        assertEquals(SpeechActorRef.player(delegate), trail.get(0).actor());
    }

    private void organization() throws IOException {
        var op = SpeechActorRef.player(owner);
        organizations.create(op, true, org, "Rail");
        organizations.setMembership(op, true, org, owner, Set.of(OrganizationRole.VIEWER), now);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void associationRequiresConsentAndRechecksMembership(boolean archive) throws Exception {
        organization();
        access(owner).configure(id, 0, 39, true, false);
        var proposal = as(delegate).propose(id, 1, LINK, org.value(), ttl).request();
        assertThrows(LibraryAccess.Denied.class, () -> as(delegate).commit(id, proposal));
        as(owner).approve(id, proposal);
        if (archive) organizations.archive(SpeechActorRef.player(owner), true, org, "test");
        else organizations.removeMembership(SpeechActorRef.player(owner), true, org, owner, now, "test");
        assertThrows(LibraryAccess.Denied.class, () -> as(delegate).commit(id, proposal));
        assertNull(ABSLibrary.readFolder(id).organizationId());
    }

    private void tombstone() throws IOException {
        ManagementState.transact(SpeechActorRef.player(owner), GlobalAuthorizationScope.INSTANCE,
                "organization.tombstone", org.value(), Map.of(), content -> new ManagementStateContent(
                        List.of(new Organization(org, "Rail", OrganizationStatus.TOMBSTONED)),
                        content.memberships(), content.grants(), content.ownershipTransfers(),
                        content.catalog(), content.pronunciationDictionary()));
    }

    @Test void retirementChecksPendingBothDirectionsAndNeverApprovesOtherDomains() throws Exception {
        organization();
        assertThrows(IllegalStateException.class, this::tombstone);
        LibraryChanges.Checkpoint pause = stage -> {
            if (stage == AFTER_DECISION) throw new IOException("pause");
        };
        var link = as(owner).propose(id, 0, LINK, org.value(), ttl).request();
        assertEquals("PENDING", as(owner, now, pause).commit(id, link).status());
        assertTrue(assertThrows(IOException.class, this::tombstone).getMessage().contains("Pending"));
        restart();
        organizations.archive(SpeechActorRef.player(owner), true, org, "retire");
        var snapshot = ManagementState.snapshot();
        assertTrue(assertThrows(IOException.class, this::tombstone).getMessage().contains("Linked"));
        assertEquals(snapshot, ManagementState.snapshot());
        var unlink = as(owner).propose(id, 1, UNLINK, "-", ttl).request();
        assertEquals("PENDING", as(owner, now, pause).commit(id, unlink).status());
        assertTrue(assertThrows(IOException.class, this::tombstone).getMessage().contains("Pending"));
        restart();
        assertTrue(assertThrows(IllegalStateException.class, this::tombstone).getMessage().contains("Non-Library"));
        assertEquals(OrganizationStatus.ARCHIVED, ManagementState.snapshot().content().organizations().get(0).status());
        assertFalse(ManagementState.snapshot().content().memberships().isEmpty());
    }

    @Test void retirementWaitsForAssociationPublication() throws Exception {
        organization();
        var link = as(owner).propose(id, 0, LINK, org.value(), ttl).request();
        var started = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending = new CompletableFuture<Future<?>>();
            as(owner, now, stage -> {
                if (stage != BEFORE_DECISION) return;
                assertTrue(Thread.holdsLock(ManagementState.class) && Thread.holdsLock(ABSLibrary.class));
                var attempt = executor.submit(() -> {
                    started.countDown();
                    assertTrue(assertThrows(IOException.class, this::tombstone).getMessage().contains("Linked"));
                });
                pending.complete(attempt);
                try {
                    assertTrue(started.await(5, TimeUnit.SECONDS));
                    assertFalse(attempt.isDone());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }).commit(id, link);
            pending.get(5, TimeUnit.SECONDS).get(5, TimeUnit.SECONDS);
            assertEquals(org, ABSLibrary.readFolder(id).organizationId());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test void incompleteRetirementScanDoesNotMutateResources() throws Exception {
        organization();
        var old = ManagementState.snapshot();
        var dir = Files.createDirectory(ABSLibrary.getRoot().resolve("legacy"));
        assertThrows(IOException.class, this::tombstone);
        for (String json : List.of("{", "{\"allowedPlayers\":[]}")) {
            Files.writeString(dir.resolve("meta.json"), json);
            assertThrows(IOException.class, this::tombstone);
            assertEquals(json, Files.readString(dir.resolve("meta.json")));
        }
        assertEquals(old, ManagementState.snapshot());
    }

    @Test void linkAndUnlinkKeepOthersAndDoNotPropagate() throws Exception {
        organization();
        var configured = access(owner).configure(id, 0, 39, true, false);
        var child = ABSLibrary.createSubFolder(configured, "Private");
        var request = as(owner).propose(id, 1, LINK, org.value(), ttl).request();
        as(owner).commit(id, request);
        organizations.removeMembership(SpeechActorRef.player(owner), true, org, owner, now, "test");
        restart();
        assertEquals(org, ABSLibrary.readFolder(id).organizationId());
        assertEquals(32, ABSLibrary.readFolder(id).permissionBits());
        var unlink = as(delegate).propose(id, 2, UNLINK, "-", ttl).request();
        as(owner).approve(id, unlink);
        as(delegate).commit(id, unlink);
        restart();
        assertNull(ABSLibrary.readFolder(id).organizationId());
        assertEquals(32, ABSLibrary.readFolder(id).permissionBits());
        assertEquals(child, ABSLibrary.readFolder(child.id()));
    }

    @Test void lostInitiatorPrivilegeCannotBeSuppliedByAnOperatorSigner() throws Exception {
        var granted = new LibraryChanges(new LibraryAccess(delegate, () -> true), p -> false, p -> "Name",
                Clock.fixed(now, ZoneOffset.UTC), stage -> {});
        var request = granted.propose(id, 0, TRANSFER, other.toString(), ttl).request();
        var signer = new LibraryChanges(new LibraryAccess(owner, () -> true), p -> false, p -> "Name",
                Clock.fixed(now, ZoneOffset.UTC), stage -> {});
        assertThrows(LibraryAccess.Denied.class, () -> signer.approve(id, request));
        assertEquals(1, ManagementStateStore.open(world).snapshot().auditEvents().size());
    }

    @Test void externalStateChangeFencesAllResourcesWithoutRollback() throws Exception {
        var request = signed();
        var view = access(owner).viewForRead();
        Files.writeString(state, "damaged");
        var error = assertThrows(ManagementState.ReconciliationRequired.class, () -> as(owner).commit(id, request));
        assertEquals(request, error.request());
        assertFalse(view.readable(id));
        assertThrows(IOException.class, () -> ABSLibrary.ensureRoot(other, "Other"));
        assertEquals("damaged", Files.readString(state));
        assertEquals(root, ABSLibrary.readStored(id));
    }

    @Test void lostOrganizationMembershipAfterDecisionDoesNotUndoIt() throws Exception {
        organization();
        var request = as(owner).propose(id, 0, LINK, org.value(), ttl).request();
        as(owner, now, stage -> {
            if (stage == AFTER_DECISION) throw new IOException("stop");
        }).commit(id, request);
        organizations.removeMembership(SpeechActorRef.player(owner), true, org, owner, now, "test");
        restart();
        assertEquals(org, ABSLibrary.readFolder(id).organizationId());
        assertEquals("COMPLETE", as(owner, now.plus(ttl), s -> {}).inspect(id, request).status());
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void actualManagementWriteFailureBeforeDecisionOrCompletion(boolean beforeDecision) throws Exception {
        var request = signed();
        Path previous = state.resolveSibling("management-state.previous.json");
        var broken = as(owner, now, stage -> {
            if (stage == (beforeDecision ? BEFORE_DECISION : AFTER_FOLDER)) {
                Files.move(previous, previous.resolveSibling("saved.previous"));
                Files.createDirectory(previous);
                Files.writeString(previous.resolve("keep"), "not a file");
            }
        });
        if (beforeDecision) {
            assertThrows(IOException.class, () -> broken.commit(id, request));
            assertEquals(root, ABSLibrary.readFolder(id));
        } else {
            assertEquals("PENDING", broken.commit(id, request).status());
            assertEquals(1, ABSLibrary.readStored(id).revision());
            assertFalse(access(other).viewForRead().readable(id));
        }
        assertEquals(beforeDecision ? 3 : 4, ManagementStateStore.open(world).snapshot().revision());
        Files.move(previous, previous.resolveSibling("blocked.previous"));
        restart();
        assertEquals(beforeDecision ? 0 : 1, ABSLibrary.readFolder(id).revision());
        assertEquals(beforeDecision ? 3 : 5, ManagementState.snapshot().auditEvents().size());
    }

    @Test void missingOrCorruptManagementNeverFallsBackToPrevious() throws Exception {
        signed();
        byte[] saved = Files.readAllBytes(state);
        Files.delete(state);
        assertThrows(IOException.class, this::restart);
        assertTrue(ABSLibrary.loadFolder(id).isEmpty());
        assertFalse(Files.exists(state));
        for (String invalid : List.of("{}", "{\"schemaVersion\":99}", new String(saved).replace("library.approve", "missing"),
                new String(saved).replaceFirst("schemaVersion", "unsupported"),
                "{\"schemaVersion\":1," + new String(saved).substring(1))) {
            Files.writeString(state, invalid);
            assertThrows(IOException.class, this::restart);
            assertEquals(invalid, Files.readString(state));
        }
    }
}
