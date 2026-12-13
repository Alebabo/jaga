package io.github.alebabo.vetum.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One row-level change. {@code before} is empty for inserts, {@code after} is empty for deletes.
 * Association values are stored as the referenced entity's id.
 */
public record Change(String entity, Object id, Type type, Map<String, Object> before, Map<String, Object> after) {

    public enum Type { INSERT, UPDATE, DELETE }

    public Change {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(type, "type");
        before = Collections.unmodifiableMap(new LinkedHashMap<>(before));
        after = Collections.unmodifiableMap(new LinkedHashMap<>(after));
    }

    /** The change that undoes this one. */
    public Change inverse() {
        Type inverseType = switch (type) {
            case INSERT -> Type.DELETE;
            case DELETE -> Type.INSERT;
            case UPDATE -> Type.UPDATE;
        };
        return new Change(entity, id, inverseType, after, before);
    }

    /** Fields whose value differs between before and after. */
    public List<String> changedFields() {
        List<String> fields = new ArrayList<>();
        Map<String, Object> all = new LinkedHashMap<>(before);
        all.putAll(after);
        for (String field : all.keySet()) {
            if (!Values.same(before.get(field), after.get(field))) {
                fields.add(field);
            }
        }
        return fields;
    }
}
