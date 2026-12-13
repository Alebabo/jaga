package io.github.alebabo.vetum.core;

import java.util.List;
import java.util.Optional;

/**
 * Persists changesets. Implementations must keep insertion order, which the hash chain relies on.
 */
public interface ChangesetStore {

    /**
     * Stores a new changeset, filling in {@code previousHash} and {@code hash} from the chain.
     * Must be atomic with respect to other appends.
     */
    Changeset append(Changeset changeset);

    /**
     * Replaces status, note and (if not null) applied changes of an existing changeset.
     * Hashed fields are never changed.
     */
    Changeset updateStatus(String id, Changeset.Status status, String note, List<Change> applied);

    Optional<Changeset> find(String id);

    /** All changesets in insertion order. */
    List<Changeset> all();
}
