package io.github.alebabo.vetum.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Decides which fields an agent may see and change.
 */
public record FieldPolicy(Set<String> masked, Set<String> hidden, Set<String> readOnly) {

    public static final String MASK = "***";

    public FieldPolicy {
        masked = Set.copyOf(masked);
        hidden = Set.copyOf(hidden);
        readOnly = Set.copyOf(readOnly);
    }

    public static FieldPolicy of(AgentExposed exposed) {
        return new FieldPolicy(Set.of(exposed.masked()), Set.of(exposed.hidden()), Set.of(exposed.readOnly()));
    }

    public static FieldPolicy open() {
        return new FieldPolicy(Set.of(), Set.of(), Set.of());
    }

    /** Returns the view an agent gets of the given field values. Insertion order is kept. */
    public Map<String, Object> redact(Map<String, Object> values) {
        Map<String, Object> view = new LinkedHashMap<>();
        values.forEach((field, value) -> {
            if (hidden.contains(field)) {
                return;
            }
            view.put(field, masked.contains(field) && value != null ? MASK : value);
        });
        return view;
    }

    /**
     * Throws if an agent filters on a field it cannot see. Filtering on a masked field would let
     * the agent recover its value by guessing, so masked fields are not filterable either.
     */
    public void checkFilterable(String field) {
        if (hidden.contains(field) || masked.contains(field)) {
            throw new PolicyViolationException("Field '" + field + "' cannot be used as a filter");
        }
    }

    /** Throws if an agent tries to change a field it must not touch. */
    public void checkWritable(String field) {
        if (hidden.contains(field) || masked.contains(field) || readOnly.contains(field)) {
            throw new PolicyViolationException("Field '" + field + "' is not writable by agents");
        }
    }
}
