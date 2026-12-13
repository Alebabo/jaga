package io.github.alebabo.vetum.core;

import java.util.HashSet;
import java.util.Set;

/**
 * Renders a changeset as a short text diff, for reviewers and for the agent's own feedback.
 */
public final class DiffRenderer {

    private DiffRenderer() {
    }

    public static String render(Changeset changeset, FieldPolicyLookup policies) {
        StringBuilder out = new StringBuilder();
        out.append("Changeset ").append(changeset.id()).append(" [").append(changeset.status()).append("]");
        if (changeset.reason() != null && !changeset.reason().isBlank()) {
            out.append(" - ").append(changeset.reason());
        }
        out.append('\n');
        for (Change change : changeset.changes()) {
            FieldPolicy policy = policies.policyFor(change.entity());
            if (policy == null) {
                Set<String> all = new HashSet<>(change.before().keySet());
                all.addAll(change.after().keySet());
                policy = new FieldPolicy(all, Set.of(), Set.of());
            }
            out.append(change.type()).append(' ').append(change.entity())
                    .append('#').append(Values.render(change.id())).append('\n');
            var before = policy.redact(change.before());
            var after = policy.redact(change.after());
            for (String field : change.changedFields()) {
                if (policy.hidden().contains(field)) {
                    continue;
                }
                out.append("  ").append(field).append(": ")
                        .append(change.type() == Change.Type.INSERT ? "" : Values.render(before.get(field)) + " -> ")
                        .append(change.type() == Change.Type.DELETE ? "(deleted)" : Values.render(after.get(field)))
                        .append('\n');
            }
        }
        return out.toString();
    }

    /** Resolves the policy for an entity name; null masks every value of that entity. */
    @FunctionalInterface
    public interface FieldPolicyLookup {
        FieldPolicy policyFor(String entity);
    }
}
