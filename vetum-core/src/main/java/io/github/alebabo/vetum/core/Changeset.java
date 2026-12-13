package io.github.alebabo.vetum.core;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A group of changes an agent proposed, waiting for (or past) human review.
 *
 * @param changes      what the agent proposed; covered by {@code hash}
 * @param hash         SHA-256 over {@code previousHash}, {@code command} and {@code changes}; see {@link ChangesetHasher}
 * @param previousHash hash of the changeset stored before this one, which chains the audit trail
 * @param revertOf     id of the changeset this one undoes, if any
 * @param note         why the status last changed, e.g. a conflict description
 * @param applied      the changes as actually executed, with database-generated ids filled in;
 *                     empty until applied. Undo works from these.
 * @param command      the action call that produced the changes, or null for direct row proposals
 * @param appliedAt    when the changes were committed; null until applied. Rollback undoes in reverse of this order.
 */
public record Changeset(
        String id,
        String agent,
        String reason,
        Instant createdAt,
        List<Change> changes,
        Status status,
        String hash,
        String previousHash,
        String revertOf,
        String note,
        List<Change> applied,
        Command command,
        Instant appliedAt) {

    public enum Status { PENDING, APPLIED, REJECTED, CONFLICT, REVERTED }

    public Changeset {
        Objects.requireNonNull(id, "id");
        changes = List.copyOf(changes);
        applied = applied == null ? List.of() : List.copyOf(applied);
    }

    public static Changeset proposed(String id, String agent, String reason, Instant createdAt,
                                     List<Change> changes, String revertOf) {
        return proposed(id, agent, reason, createdAt, changes, revertOf, null);
    }

    public static Changeset proposed(String id, String agent, String reason, Instant createdAt,
                                     List<Change> changes, String revertOf, Command command) {
        return new Changeset(id, agent, reason, createdAt, changes, Status.PENDING, null, null, revertOf, null, null,
                command, null);
    }

    /** New status and note; {@code newApplied} and {@code newAppliedAt} replace the old values unless null. */
    public Changeset withStatus(Status newStatus, String newNote, List<Change> newApplied, Instant newAppliedAt) {
        return new Changeset(id, agent, reason, createdAt, changes, newStatus, hash, previousHash, revertOf,
                newNote, newApplied == null ? applied : newApplied, command,
                newAppliedAt == null ? appliedAt : newAppliedAt);
    }

    Changeset withHashes(String newHash, String newPreviousHash) {
        return new Changeset(id, agent, reason, createdAt, changes, status, newHash, newPreviousHash, revertOf,
                note, applied, command, appliedAt);
    }
}
