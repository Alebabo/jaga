package io.github.alebabo.vetum.spring;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnitUtil;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.DirectFieldAccessor;
import org.springframework.core.convert.ConversionService;
import org.springframework.format.support.DefaultFormattingConversionService;

/**
 * Reads and writes entity fields by name. Associations are read and written as the target's id,
 * so agents never see object graphs.
 */
public class EntityAccess {

    private final EntityManager entityManager;
    private final PersistenceUnitUtil persistenceUnitUtil;
    private final EntityManagerFactory entityManagerFactory;
    private final ConversionService conversion = new DefaultFormattingConversionService();

    public EntityAccess(EntityManager entityManager, EntityManagerFactory entityManagerFactory) {
        this.entityManager = entityManager;
        this.entityManagerFactory = entityManagerFactory;
        this.persistenceUnitUtil = entityManagerFactory.getPersistenceUnitUtil();
    }

    public Map<String, Object> read(ExposedEntity type, Object entity) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (String field : type.fields().keySet()) {
            values.put(field, read(type, entity, field));
        }
        return values;
    }

    public Object read(ExposedEntity type, Object entity, String field) {
        Object value = new DirectFieldAccessor(entity).getPropertyValue(field);
        if (value != null && type.fields().get(field).association() != null) {
            return persistenceUnitUtil.getIdentifier(value);
        }
        return value;
    }

    public void write(ExposedEntity type, Object entity, String field, Object value) {
        ExposedEntity.Field target = type.fields().get(field);
        Object converted;
        if (value == null) {
            converted = null;
        } else if (target.association() != null) {
            converted = entityManager.getReference(target.association(), convert(value, idTypeOf(target.association())));
        } else {
            converted = convert(value, target.javaType());
        }
        new DirectFieldAccessor(entity).setPropertyValue(field, converted);
    }

    public Object convertId(ExposedEntity type, Object rawId) {
        return convert(rawId, type.idType());
    }

    public Object convert(Object value, Class<?> targetType) {
        try {
            return conversion.convert(value, targetType);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(
                    "Cannot convert '" + value + "' to " + targetType.getSimpleName(), e);
        }
    }

    private Class<?> idTypeOf(Class<?> entityType) {
        return entityManagerFactory.getMetamodel().entity(entityType).getIdType().getJavaType();
    }
}
