package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.FieldPolicy;
import java.util.Map;

/**
 * An entity reachable by agents, with the metadata the tools need.
 *
 * @param name            JPA entity name, used in changesets
 * @param toolPrefix      prefix of the generated tool names
 * @param versionField    {@code @Version} attribute, or null
 * @param idGenerated     whether the database assigns ids, so inserts must not set one
 * @param fields          singular attributes in declaration order; collections are not exposed
 */
public record ExposedEntity(
        String name,
        String toolPrefix,
        String description,
        Class<?> javaType,
        String idField,
        Class<?> idType,
        String versionField,
        boolean idGenerated,
        boolean writes,
        int maxResults,
        FieldPolicy policy,
        Map<String, Field> fields) {

    /**
     * @param association target entity type if this field references another entity, else null.
     *                    Association values are exchanged with agents as the target's id.
     */
    public record Field(String name, Class<?> javaType, Class<?> association) {
    }

    public boolean isSystemField(String field) {
        return field.equals(idField) || field.equals(versionField);
    }
}
