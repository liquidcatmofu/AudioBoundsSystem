package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import io.github.liquidcatmofu.abs.authorization.SpeechAuditEvent;

import java.time.Instant;
import java.util.*;

import static io.github.liquidcatmofu.abs.library.LibraryOwnershipPolicy.*;

/** Management v2 record. Never serialize this storage type into a Web response. */
public record LibraryChange(UUID id, Kind kind, LibraryFolder before, UUID initiator,
                            String target, String expiresAt, List<UUID> approvals,
                            Status status, LibraryFolder after, String reason) {
    public enum Kind { TRANSFER, LINK, UNLINK, RECOVERY }
    public enum Status { OPEN, PENDING, COMPLETE }

    public LibraryChange {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(status);
        Objects.requireNonNull(before);
        Objects.requireNonNull(target);
        approvals = List.copyOf(approvals);
        boolean recovery = kind == Kind.RECOVERY;
        if (recovery != (reason != null) || recovery && (reason.isBlank() || !approvals.isEmpty() || status == Status.OPEN)
                || (status == Status.OPEN) != (after == null) || new HashSet<>(approvals).size() != approvals.size())
            throw new IllegalArgumentException("Invalid Library change");
        Change change = change(kind, target);
        if (change instanceof Transfer transfer && !transfer.newOwner().toString().equals(target)
                || kind == Kind.LINK && !((Association) change).destination().value().equals(target))
            throw new IllegalArgumentException("Noncanonical change target");
        new Request(id, before.id(), before.revision(), before.ownerUuid(), initiator,
                change, Instant.parse(expiresAt), Set.copyOf(approvals));
        if (change instanceof Association a && Objects.equals(a.destination(), before.organizationId()))
            throw new IllegalArgumentException("Unchanged association");
        if (after != null) {
            if (!recovery && (!approvals.contains(before.ownerUuid())
                    || change instanceof Transfer t && !approvals.contains(t.newOwner())))
                throw new IllegalArgumentException("Missing Library consent");
            LibraryFolder expected = change instanceof Transfer t
                    ? new LibraryFolder(before.id(), before.displayName(), before.parentId(), t.newOwner(),
                            after.ownerName(), before.organizationId(), before.permissionBits(), before.revision())
                    : new LibraryFolder(before.id(), before.displayName(), before.parentId(), before.ownerUuid(),
                            before.ownerName(), ((Association) change).destination(), before.permissionBits() & ~7, before.revision());
            if (!expected.nextRevision().equals(after)) throw new IllegalArgumentException("Invalid Library decision");
        }
    }

    static Change change(Kind kind, String target) {
        return switch (kind) {
            case TRANSFER, RECOVERY -> new Transfer(UUID.fromString(target));
            case LINK -> new Association(new OrganizationId(target));
            case UNLINK -> {
                if (!"-".equals(target)) throw new IllegalArgumentException();
                yield new Association(null);
            }
        };
    }

    Request request() {
        return new Request(id, before.id(), before.revision(), before.ownerUuid(), initiator,
                change(kind, target), Instant.parse(expiresAt), Set.copyOf(approvals));
    }

    LibraryChange transition(List<UUID> signed, Status next, LibraryFolder result) {
        return new LibraryChange(id, kind, before, initiator, target, expiresAt, signed, next, result, reason);
    }

    public String action() {
        return switch (status) {
            case OPEN -> approvals.size() == initialSignatures() ? "library.propose" : "library.approve";
            case PENDING -> kind == Kind.RECOVERY ? "library.recover" : "library.decide";
            case COMPLETE -> "library.applied";
        };
    }

    private int initialSignatures() {
        return (kind == Kind.LINK || kind == Kind.UNLINK) && initiator.equals(before.ownerUuid()) ? 1 : 0;
    }

    public Map<String, String> details() {
        Map<String, String> data = new HashMap<>();
        data.put("request", id.toString());
        data.put("folder", before.id());
        data.put("kind", kind.name());
        data.put("owner", before.ownerUuid().toString());
        data.put("from", kind == Kind.LINK || kind == Kind.UNLINK
                ? (before.organizationId() == null ? "-" : before.organizationId().value()) : before.ownerUuid().toString());
        data.put("to", target);
        data.put("revision", Long.toString(before.revision()));
        data.put("nextRevision", Long.toString(Math.incrementExact(before.revision())));
        data.put("expiresAt", expiresAt);
        if (reason != null) data.put("reason", reason);
        return Map.copyOf(data);
    }

    /** Cross-check the append-only audit trail, including the identity of each explicit signer. */
    public static void validateHistory(List<LibraryChange> records, List<SpeechAuditEvent> events) {
        Map<String, List<SpeechAuditEvent>> byId = new HashMap<>();
        for (var event : events) {
            if (event.action().startsWith("library."))
                byId.computeIfAbsent(event.targetId(), key -> new ArrayList<>()).add(event);
        }
        Set<String> pending = new HashSet<>();
        Set<String> decisions = new HashSet<>();
        for (var record : records) {
            var trail = byId.remove(record.id.toString());
            if (trail == null || trail.stream().anyMatch(e -> !record.details().equals(e.details())))
                throw new IllegalArgumentException("Library audit mismatch");
            int index = 0;
            if (record.kind == Kind.RECOVERY) {
                check(trail, index++, "library.recover", record.initiator);
            } else {
                check(trail, index++, "library.propose", record.initiator);
                if (record.initialSignatures() == 1 && !record.approvals.get(0).equals(record.initiator))
                    throw new IllegalArgumentException("Missing Owner consent");
                for (int i = record.initialSignatures(); i < record.approvals.size(); i++)
                    check(trail, index++, "library.approve", record.approvals.get(i));
                if (record.status != Status.OPEN) check(trail, index++, "library.decide", record.initiator);
            }
            if (record.status == Status.COMPLETE) check(trail, index++, "library.applied", null);
            if (index != trail.size() || record.status == Status.PENDING && !pending.add(record.before.id())
                    || record.status != Status.OPEN && !decisions.add(record.before.id() + "/" + record.before.revision()))
                throw new IllegalArgumentException("Duplicate Library transition");
        }
        if (!byId.isEmpty()) throw new IllegalArgumentException("Orphaned Library audit");
    }

    private static void check(List<SpeechAuditEvent> trail, int index, String action, UUID player) {
        var event = trail.get(index);
        if (!action.equals(event.action()) || player != null && !event.actor().equals(SpeechActorRef.player(player)))
            throw new IllegalArgumentException("Unexpected Library audit event");
    }
}
