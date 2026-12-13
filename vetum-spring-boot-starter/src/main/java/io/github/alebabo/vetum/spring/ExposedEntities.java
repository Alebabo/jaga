package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.AgentExposed;
import io.github.alebabo.vetum.core.FieldPolicy;
import io.github.alebabo.vetum.core.PolicyViolationException;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.SingularAttribute;
import java.lang.reflect.AnnotatedElement;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.data.repository.support.Repositories;

/**
 * Registry of entities whose repository carries {@link AgentExposed}.
 */
public class ExposedEntities {

    private final Map<String, ExposedEntity> byName = new LinkedHashMap<>();
    private final Map<Class<?>, ExposedEntity> byType = new LinkedHashMap<>();

    public static ExposedEntities scan(ListableBeanFactory beanFactory, EntityManagerFactory entityManagerFactory) {
        ExposedEntities registry = new ExposedEntities();
        Repositories repositories = new Repositories(beanFactory);
        for (Class<?> domainType : repositories) {
            repositories.getRepositoryInformationFor(domainType)
                    .map(info -> AnnotationUtils.findAnnotation(info.getRepositoryInterface(), AgentExposed.class))
                    .ifPresent(exposed -> registry.add(
                            describe(entityManagerFactory.getMetamodel().entity(domainType), exposed)));
        }
        return registry;
    }

    void add(ExposedEntity entity) {
        byName.put(entity.name(), entity);
        byType.put(entity.javaType(), entity);
    }

    public Collection<ExposedEntity> all() {
        return byName.values();
    }

    public Optional<ExposedEntity> byType(Class<?> type) {
        return Optional.ofNullable(byType.get(type));
    }

    public Optional<ExposedEntity> find(String name) {
        return Optional.ofNullable(byName.get(name));
    }

    public ExposedEntity byName(String name) {
        ExposedEntity entity = byName.get(name);
        if (entity == null) {
            throw new PolicyViolationException("Entity '" + name + "' is not exposed to agents");
        }
        return entity;
    }

    public FieldPolicy policyFor(String entityName) {
        return byName(entityName).policy();
    }

    private static ExposedEntity describe(EntityType<?> type, AgentExposed exposed) {
        String idField = null;
        Class<?> idType = null;
        String versionField = null;
        boolean idGenerated = false;
        Map<String, ExposedEntity.Field> fields = new LinkedHashMap<>();
        for (SingularAttribute<?, ?> attribute : type.getSingularAttributes()) {
            if (attribute.isId()) {
                idField = attribute.getName();
                idType = attribute.getJavaType();
                idGenerated = attribute.getJavaMember() instanceof AnnotatedElement member
                        && member.isAnnotationPresent(GeneratedValue.class);
            }
            if (attribute.isVersion()) {
                versionField = attribute.getName();
            }
            Class<?> association = attribute.isAssociation() ? attribute.getJavaType() : null;
            fields.put(attribute.getName(), new ExposedEntity.Field(attribute.getName(), attribute.getJavaType(), association));
        }
        if (idField == null) {
            throw new IllegalStateException(type.getName() + ": composite ids are not supported yet");
        }
        String prefix = exposed.name().isBlank() ? snakeCase(type.getName()) : exposed.name();
        return new ExposedEntity(type.getName(), prefix, exposed.description(), type.getJavaType(), idField, idType,
                versionField, idGenerated, exposed.writes(), exposed.maxResults(), FieldPolicy.of(exposed), fields);
    }

    static String snakeCase(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase();
    }
}
