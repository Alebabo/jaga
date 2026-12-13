package io.github.alebabo.vetum.core;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Keeps changesets in memory. Fine for demos and tests; everything is lost on restart.
 */
public class InMemoryChangesetStore implements ChangesetStore {

    private final Map<String, Changeset> changesets = new LinkedHashMap<>();
    private String lastHash = ChangesetHasher.GENESIS;

    @Override
    public synchronized Changeset append(Changeset changeset) {
        if (changesets.containsKey(changeset.id())) {
            throw new IllegalArgumentException("Changeset " + changeset.id() + " already exists");
        }
        Changeset chained = changeset.withHashes(
                ChangesetHasher.hash(lastHash, changeset.command(), changeset.changes()), lastHash);
        changesets.put(chained.id(), chained);
        lastHash = chained.hash();
        return chained;
    }

    @Override
    public synchronized Changeset updateStatus(String id, Changeset.Status status, String note, List<Change> applied,
                                               Instant appliedAt) {
        Changeset existing = changesets.get(id);
        if (existing == null) {
            throw new NoSuchElementException("No changeset " + id);
        }
        Changeset updated = existing.withStatus(status, note, applied, appliedAt);
        changesets.put(id, updated);
        return updated;
    }

    @Override
    public synchronized Optional<Changeset> find(String id) {
        return Optional.ofNullable(changesets.get(id));
    }

    @Override
    public synchronized List<Changeset> all() {
        return new ArrayList<>(changesets.values());
    }
}
