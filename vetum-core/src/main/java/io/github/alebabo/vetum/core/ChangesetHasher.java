package io.github.alebabo.vetum.core;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Hashes changes into a chain: each hash covers the previous one, so editing or removing
 * any stored changeset breaks every hash after it.
 */
public final class ChangesetHasher {

    public static final String GENESIS = "0".repeat(64);

    private ChangesetHasher() {
    }

    public static String hash(String previousHash, List<Change> changes) {
        return hash(previousHash, null, changes);
    }

    public static String hash(String previousHash, Command command, List<Change> changes) {
        StringBuilder canonical = new StringBuilder(previousHash).append('\n');
        if (command != null) {
            canonical.append("CALL ").append(command.action()).append(' ').append(command.arguments()).append('\n');
        }
        for (Change change : changes) {
            canonical.append(change.type()).append(' ')
                    .append(change.entity()).append('#').append(Values.render(change.id()))
                    .append(' ').append(canonicalMap(change.before()))
                    .append(" -> ").append(canonicalMap(change.after()))
                    .append('\n');
        }
        return Hashing.sha256(canonical.toString());
    }

    /** Index of the first changeset whose hash doesn't match, or -1 if the chain is intact. */
    public static int firstBrokenLink(List<Changeset> chain) {
        String previous = GENESIS;
        for (int i = 0; i < chain.size(); i++) {
            Changeset changeset = chain.get(i);
            if (!changeset.previousHash().equals(previous)
                    || !changeset.hash().equals(hash(previous, changeset.command(), changeset.changes()))) {
                return i;
            }
            previous = changeset.hash();
        }
        return -1;
    }

    private static String canonicalMap(Map<String, Object> values) {
        StringBuilder out = new StringBuilder("{");
        new TreeMap<>(values).forEach((key, value) ->
                out.append(key).append('=').append(Values.render(value)).append(';'));
        return out.append('}').toString();
    }
}
