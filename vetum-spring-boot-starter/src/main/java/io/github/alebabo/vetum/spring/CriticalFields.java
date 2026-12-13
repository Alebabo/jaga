package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.Change;
import io.github.alebabo.vetum.core.Critical;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which entity fields carry {@link Critical}, across all JPA entities (exposed to agents or not).
 */
public class CriticalFields {

    /** entity name -> field -> why it is critical */
    private final Map<String, Map<String, String>> fields = new LinkedHashMap<>();

    public CriticalFields(EntityManagerFactory entityManagerFactory) {
        for (EntityType<?> entity : entityManagerFactory.getMetamodel().getEntities()) {
            for (Attribute<?, ?> attribute : entity.getAttributes()) {
                if (attribute.getJavaMember() instanceof Field field && field.isAnnotationPresent(Critical.class)) {
                    fields.computeIfAbsent(entity.getName(), k -> new LinkedHashMap<>())
                            .put(attribute.getName(), field.getAnnotation(Critical.class).value());
                }
            }
        }
    }

    /** Why the field is critical, or null if it isn't. */
    public String reason(String entity, String field) {
        return fields.getOrDefault(entity, Map.of()).get(field);
    }

    public boolean touchesCritical(List<Change> changes) {
        for (Change change : changes) {
            for (String field : change.changedFields()) {
                if (reason(change.entity(), field) != null) {
                    return true;
                }
            }
        }
        return false;
    }
}
