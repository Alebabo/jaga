package io.github.alebabo.vetum.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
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
        StringBuilder canonical = new StringBuilder(previousHash).append('\n');
        for (Change change : changes) {
            canonical.append(change.type()).append(' ')
                    .append(change.entity()).append('#').append(Values.render(change.id()))
                    .append(' ').append(canonicalMap(change.before()))
                    .append(" -> ").append(canonicalMap(change.after()))
                    .append('\n');
        }
        return sha256(canonical.toString());
    }

    /** Index of the first changeset whose hash doesn't match, or -1 if the chain is intact. */
    public static int firstBrokenLink(List<Changeset> chain) {
        String previous = GENESIS;
        for (int i = 0; i < chain.size(); i++) {
            Changeset changeset = chain.get(i);
            if (!changeset.previousHash().equals(previous)
                    || !changeset.hash().equals(hash(previous, changeset.changes()))) {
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

    private static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every JVM", e);
        }
    }
}
