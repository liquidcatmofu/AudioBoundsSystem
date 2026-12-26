package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.AudioBoundsSystem;
import io.github.liquidcatmofu.abs.authorization.ManagementState;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechActorType;
import io.github.liquidcatmofu.abs.io.AtomicFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

import static io.github.liquidcatmofu.abs.library.FolderAccess.Permission.CONFIGURE;
import static io.github.liquidcatmofu.abs.library.LibraryChange.Kind.*;
import static io.github.liquidcatmofu.abs.library.LibraryChange.Status.*;
import static io.github.liquidcatmofu.abs.library.LibraryOwnershipPolicy.*;

/** All transitions are serialized with organization transactions, then Library writes. */
public final class LibraryChanges {
    private final LibraryAccess actor;
    private final Predicate<UUID> operator;
    private final Function<UUID, String> playerName;
    private final Clock clock;
    private final Checkpoint checkpoint;

    enum Stage { BEFORE_DECISION, AFTER_DECISION, AFTER_FOLDER, AFTER_COMPLETION }
    interface Checkpoint { void at(Stage stage) throws IOException; }

    public LibraryChanges(LibraryAccess actor, Predicate<UUID> operator, Function<UUID, String> playerName) {
        this(actor, operator, playerName, Clock.systemUTC(), stage -> {});
    }

    LibraryChanges(LibraryAccess actor, Predicate<UUID> operator, Function<UUID, String> playerName,
                   Clock clock, Checkpoint checkpoint) {
        this.actor = actor;
        this.operator = operator;
        this.playerName = playerName;
        this.clock = clock;
        this.checkpoint = checkpoint;
    }

    public record Result(UUID request, String folder, long revision, String kind, UUID initiator,
                         String from, String to, String expiresAt, String status,
                         boolean ownerApproved, boolean targetApproved) {}

    private Result result(LibraryChange c) {
        boolean expired = c.status() == OPEN && !clock.instant().isBefore(Instant.parse(c.expiresAt()));
        return new Result(c.id(), c.before().id(), c.before().revision(), c.kind().name(), c.initiator(),
                c.details().get("from"), c.target(), c.expiresAt(), expired ? "EXPIRED" : c.status().name(),
                c.approvals().contains(c.before().ownerUuid()),
                c.kind() == TRANSFER && c.approvals().contains(UUID.fromString(c.target())));
    }

    private LibraryChange find(String folder, UUID id) {
        return ManagementState.librarySnapshot().libraryChanges().stream()
                .filter(c -> c.id().equals(id) && c.before().id().equals(folder))
                .findFirst().orElseThrow(LibraryAccess.Denied::new);
    }

    public Result inspect(String folder, UUID id) throws IOException {
        return actor.locked(view -> {
            LibraryChange c = find(folder, id);
            if (!view.operator() && !c.initiator().equals(actor.player()) && !c.before().ownerUuid().equals(actor.player())
                    && !((c.kind() == TRANSFER || c.kind() == RECOVERY) && c.target().equals(actor.player().toString())))
                throw new LibraryAccess.Denied();
            return result(c);
        });
    }

    public Result propose(String folder, long revision, LibraryChange.Kind kind, String target, Duration lifetime)
            throws IOException {
        if (kind == RECOVERY || lifetime.isNegative() || lifetime.isZero()) throw new IllegalArgumentException();
        return actor.locked(view -> {
            LibraryFolder before = view.require(folder, CONFIGURE).folder();
            if (before.revision() != revision) throw new LibraryAccess.Conflict();
            var current = new Current(before, actor.player(), view.operator(), view.directory(), clock.instant());
            var request = current.propose(UUID.randomUUID(), LibraryChange.change(kind, target),
                    current.now().plus(lifetime));
            var change = new LibraryChange(request.id(), kind, before, actor.player(), target,
                    request.expiresAt().toString(), List.copyOf(request.approvals()), OPEN, null, null);
            ManagementState.recordLibrary(SpeechActorRef.player(actor.player()), null, change);
            return result(change);
        });
    }

    private Current current(LibraryAccess.View view, LibraryChange c) {
        var folder = view.checked(c.before().id());
        if (!folder.equals(c.before()) || c.status() != OPEN) throw new LibraryAccess.Conflict();
        boolean op = actor.player().equals(c.initiator()) ? view.operator() : operator.test(c.initiator());
        return new Current(folder, c.initiator(), op, view.directory(), clock.instant());
    }

    public Result approve(String folder, UUID id) throws IOException {
        return actor.locked(view -> {
            var c = find(folder, id);
            if (!c.before().ownerUuid().equals(actor.player())
                    && !(c.kind() == TRANSFER && c.target().equals(actor.player().toString())))
                throw new LibraryAccess.Denied();
            current(view, c).approve(c.request(), actor.player());
            var signed = new ArrayList<>(c.approvals());
            signed.add(actor.player());
            var updated = c.transition(signed, OPEN, null);
            ManagementState.recordLibrary(SpeechActorRef.player(actor.player()), c, updated);
            return result(updated);
        });
    }

    public Result commit(String folder, UUID id) throws IOException {
        return actor.locked(view -> {
            var c = find(folder, id);
            if (!actor.player().equals(c.initiator())) throw new LibraryAccess.Denied();
            if (c.status() != OPEN) return result(c);
            String name = c.kind() == TRANSFER ? playerName.apply(UUID.fromString(c.target())) : null;
            var candidate = current(view, c).candidate(c.request(), name);
            return decide(c, c.transition(c.approvals(), PENDING, candidate.nextRevision()));
        });
    }

    public Result overrideOwner(String folder, long revision, UUID owner, String reason) throws IOException {
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException();
        return actor.locked(view -> {
            if (!view.operator()) throw new LibraryAccess.Denied();
            var before = view.require(folder, CONFIGURE).folder();
            if (before.revision() != revision) throw new LibraryAccess.Conflict();
            var after = new LibraryFolder(folder, before.displayName(), before.parentId(), owner,
                    playerName.apply(owner), before.organizationId(), before.permissionBits(), revision).nextRevision();
            return decide(null, new LibraryChange(UUID.randomUUID(), RECOVERY, before, actor.player(),
                    owner.toString(), clock.instant().toString(), List.of(), PENDING, after,
                    java.text.Normalizer.normalize(reason.strip(), java.text.Normalizer.Form.NFC)));
        });
    }

    private Result decide(LibraryChange previous, LibraryChange decision) throws IOException {
        checkpoint.at(Stage.BEFORE_DECISION);
        ManagementState.recordLibrary(SpeechActorRef.player(actor.player()), previous, decision);
        try {
            checkpoint.at(Stage.AFTER_DECISION);
            return result(apply(decision, checkpoint));
        } catch (ManagementState.ReconciliationRequired uncertain) {
            throw uncertain;
        } catch (IOException failure) {
            AudioBoundsSystem.LOGGER.error("ABS: check committed Library request {}", decision.id(), failure);
            return result(find(decision.before().id(), decision.id()));
        }
    }

    /** Startup replay consumes durable decisions only. Never reauthorize or increment an already-applied revision. */
    public static void recover() {
        synchronized (ManagementState.class) {
            synchronized (ABSLibrary.class) {
                for (var c : ManagementState.librarySnapshot().libraryChanges()) {
                    if (c.status() != PENDING) continue;
                    try {
                        apply(c, stage -> {});
                    } catch (IOException failure) {
                        AudioBoundsSystem.LOGGER.error("ABS: Library folder {} suspended, request {} needs reconciliation",
                                c.before().id(), c.id(), failure);
                    }
                }
            }
        }
    }

    private static LibraryChange apply(LibraryChange decision, Checkpoint checkpoint) throws IOException {
        String id = decision.before().id();
        LibraryFolder stored = ABSLibrary.readStored(id);
        if (stored.equals(decision.before())) {
            Path metadata = ABSLibrary.getRoot().resolve(id).resolve("meta.json");
            AtomicFiles.replaceAtomically(metadata,
                    LibraryFolderMetadata.encodePreserving(metadata, decision.after())
                            .getBytes(StandardCharsets.UTF_8));
        } else if (!stored.equals(decision.after())) {
            throw new IOException("Neither expected Library generation matches " + id);
        }
        if (!ABSLibrary.readStored(id).equals(decision.after()))
            throw new IOException("Library replacement could not be verified: " + id);
        checkpoint.at(Stage.AFTER_FOLDER);
        var done = decision.transition(decision.approvals(), COMPLETE, decision.after());
        ManagementState.recordLibrary(new SpeechActorRef(SpeechActorType.SYSTEM, "abs", "library"), decision, done);
        checkpoint.at(Stage.AFTER_COMPLETION);
        return done;
    }
}
