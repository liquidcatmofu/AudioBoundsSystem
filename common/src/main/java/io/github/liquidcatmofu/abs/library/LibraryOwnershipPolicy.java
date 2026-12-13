package io.github.liquidcatmofu.abs.library;

import io.github.liquidcatmofu.abs.authorization.OrganizationId;
import io.github.liquidcatmofu.abs.authorization.OrganizationStatus;
import io.github.liquidcatmofu.authorization.api.OrganizationDirectory;

import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static io.github.liquidcatmofu.abs.library.FolderAccess.Permission.CONFIGURE;

/** S8 decisions only. Inputs come from the host and the latest stored request, never from client claims. */
final class LibraryOwnershipPolicy {
    private LibraryOwnershipPolicy() {}

    sealed interface Change permits Transfer, Association {}
    record Transfer(UUID newOwner) implements Change {
        Transfer { Objects.requireNonNull(newOwner); }
    }
    /** A null destination means explicit unlink. */
    record Association(OrganizationId destination) implements Change {}

    record Request(UUID id, String folderId, long revision, UUID owner, UUID initiator,
                   Change change, Instant expiresAt, Set<UUID> approvals) {
        Request {
            Objects.requireNonNull(id);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(initiator);
            Objects.requireNonNull(change);
            Objects.requireNonNull(expiresAt);
            approvals = Set.copyOf(approvals);
            if (!ABSLibrary.isSafeId(folderId) || revision < 0
                    || change instanceof Transfer t && owner.equals(t.newOwner())
                    || !required(owner, change).containsAll(approvals)) throw new IllegalArgumentException();
        }

        private static Set<UUID> required(UUID owner, Change change) {
            return change instanceof Transfer t ? Set.of(owner, t.newOwner()) : Set.of(owner);
        }
    }

    /** Rebuild at each transition. OP refers to the initiator, even when another player approves. */
    record Current(LibraryFolder folder, UUID initiator, boolean operator,
                   OrganizationDirectory.Snapshot directory, Instant now) {
        Current {
            Objects.requireNonNull(folder);
            Objects.requireNonNull(initiator);
            Objects.requireNonNull(now);
        }

        Request propose(UUID id, Change change, Instant expiresAt) {
            UUID owner = folder.ownerUuid();
            // Only an Owner's explicit association command constitutes direct consent.
            Set<UUID> consent = change instanceof Association && owner.equals(initiator)
                    ? Set.of(owner) : Set.of();
            Request request = new Request(id, folder.id(), folder.revision(), owner, initiator,
                    change, expiresAt, consent);
            validate(request);
            return request;
        }

        Request approve(Request request, UUID signer) {
            validate(request);
            if (!Request.required(request.owner(), request.change()).contains(signer))
                throw new LibraryAccess.Denied();
            var approvals = new HashSet<>(request.approvals());
            if (!approvals.add(signer)) throw new LibraryAccess.Conflict();
            return new Request(request.id(), request.folderId(), request.revision(), request.owner(),
                    request.initiator(), request.change(), request.expiresAt(), approvals);
        }

        private void validate(Request request) {
            if (!folder.id().equals(request.folderId()) || folder.revision() != request.revision()
                    || !folder.ownerUuid().equals(request.owner()) || !now.isBefore(request.expiresAt()))
                throw new LibraryAccess.Conflict();
            if (!initiator.equals(request.initiator())
                    || !FolderAccess.evaluate(folder, initiator, operator, directory).allows(CONFIGURE))
                throw new LibraryAccess.Denied();
            if (request.change() instanceof Association association) {
                OrganizationId target = association.destination();
                if (Objects.equals(target, folder.organizationId())) throw new LibraryAccess.Conflict();
                if (target != null && (directory == null
                        || directory.organizations().stream().noneMatch(o ->
                            target.equals(o.id()) && o.status() == OrganizationStatus.ACTIVE)
                        || directory.memberships().stream().noneMatch(m ->
                            target.equals(m.organizationId()) && folder.ownerUuid().equals(m.playerId()))))
                    throw new LibraryAccess.Denied();
            }
        }

        /** Candidate at the expected revision. Saving, auditing and consuming the request are separate concerns. */
        LibraryFolder candidate(Request request, String newOwnerName) {
            validate(request);
            if (!request.approvals().equals(Request.required(request.owner(), request.change())))
                throw new LibraryAccess.Denied();
            if (request.change() instanceof Transfer transfer) {
                return new LibraryFolder(folder.id(), folder.displayName(), folder.parentId(), transfer.newOwner(),
                        newOwnerName, folder.organizationId(), folder.permissionBits(), folder.revision());
            }
            return new LibraryFolder(folder.id(), folder.displayName(), folder.parentId(), folder.ownerUuid(),
                    folder.ownerName(), ((Association) request.change()).destination(),
                    folder.permissionBits() & ~7, folder.revision());
        }
    }
}
