package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.Change;
import io.github.alebabo.vetum.core.Values;
import jakarta.persistence.EntityManager;
import java.util.Map;
import org.springframework.beans.BeanUtils;

/**
 * Replays a recorded change against the current database state. Before touching a row it checks
 * that the fields the change depends on still hold the values seen when the change was proposed;
 * otherwise it throws {@link ConflictException} rather than overwrite someone else's edit.
 */
class ChangeApplier {

    private final EntityManager entityManager;
    private final EntityAccess access;
    private final ExposedEntities entities;

    ChangeApplier(EntityManager entityManager, EntityAccess access, ExposedEntities entities) {
        this.entityManager = entityManager;
        this.access = access;
        this.entities = entities;
    }

    void apply(Change change) {
        apply(change, true);
    }

    /**
     * @param checkVersion false when undoing: the changed fields must still hold what the change set,
     *                     but unrelated later edits (which bump {@code @Version}) don't block the undo
     */
    void apply(Change change, boolean checkVersion) {
        ExposedEntity type = entities.byName(change.entity());
        switch (change.type()) {
            case UPDATE -> {
                Object entity = load(type, change);
                for (String field : change.changedFields()) {
                    if (checkVersion || !field.equals(type.versionField())) {
                        expect(type, entity, field, change.before().get(field), change);
                    }
                }
                if (checkVersion) {
                    expectVersion(type, entity, change);
                }
                for (String field : change.changedFields()) {
                    if (!type.isSystemField(field)) {
                        access.write(type, entity, field, change.after().get(field));
                    }
                }
            }
            case INSERT -> {
                Object entity = BeanUtils.instantiateClass(type.javaType());
                for (Map.Entry<String, Object> value : change.after().entrySet()) {
                    String field = value.getKey();
                    boolean assignedByDatabase = field.equals(type.versionField())
                            || (field.equals(type.idField()) && type.idGenerated());
                    if (!assignedByDatabase && type.fields().containsKey(field)) {
                        access.write(type, entity, field, value.getValue());
                    }
                }
                entityManager.persist(entity);
            }
            case DELETE -> {
                Object entity = load(type, change);
                for (String field : change.before().keySet()) {
                    if (type.fields().containsKey(field) && (checkVersion || !field.equals(type.versionField()))) {
                        expect(type, entity, field, change.before().get(field), change);
                    }
                }
                entityManager.remove(entity);
            }
        }
    }

    private Object load(ExposedEntity type, Change change) {
        Object entity = entityManager.find(type.javaType(), access.convertId(type, change.id()));
        if (entity == null) {
            throw new ConflictException(change.entity() + "#" + Values.render(change.id()) + " no longer exists");
        }
        return entity;
    }

    private void expectVersion(ExposedEntity type, Object entity, Change change) {
        if (type.versionField() != null && change.before().containsKey(type.versionField())) {
            expect(type, entity, type.versionField(), change.before().get(type.versionField()), change);
        }
    }

    private void expect(ExposedEntity type, Object entity, String field, Object expected, Change change) {
        Object current = access.read(type, entity, field);
        if (!Values.same(current, expected)) {
            throw new ConflictException(change.entity() + "#" + Values.render(change.id()) + "." + field
                    + " is now " + Values.render(current) + ", expected " + Values.render(expected));
        }
    }
}
