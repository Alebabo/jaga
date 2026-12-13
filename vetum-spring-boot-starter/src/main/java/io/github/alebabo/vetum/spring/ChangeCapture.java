package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.Change;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.metamodel.EntityType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.hibernate.Hibernate;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.event.spi.PostDeleteEvent;
import org.hibernate.event.spi.PostDeleteEventListener;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;

/**
 * Records row changes Hibernate flushes on the current thread, but only between
 * {@link #begin()} and {@link #end()}. Outside that window it does nothing.
 */
public class ChangeCapture implements PostInsertEventListener, PostUpdateEventListener, PostDeleteEventListener {

    private final ThreadLocal<List<Change>> recording = new ThreadLocal<>();
    private final PersistenceUnitUtil persistenceUnitUtil;
    private final Set<Class<?>> entityTypes;

    public ChangeCapture(EntityManagerFactory entityManagerFactory) {
        this.persistenceUnitUtil = entityManagerFactory.getPersistenceUnitUtil();
        this.entityTypes = entityManagerFactory.getMetamodel().getEntities().stream()
                .map(EntityType::getJavaType)
                .collect(Collectors.toSet());
    }

    public void register(EntityManagerFactory entityManagerFactory) {
        EventListenerRegistry registry = entityManagerFactory.unwrap(SessionFactoryImplementor.class)
                .getServiceRegistry().getService(EventListenerRegistry.class);
        registry.appendListeners(EventType.POST_INSERT, this);
        registry.appendListeners(EventType.POST_UPDATE, this);
        registry.appendListeners(EventType.POST_DELETE, this);
    }

    public void begin() {
        if (recording.get() != null) {
            throw new IllegalStateException("Change capture is already active on this thread");
        }
        recording.set(new ArrayList<>());
    }

    /** Stops recording and returns what was captured. */
    public List<Change> end() {
        List<Change> changes = recording.get();
        recording.remove();
        return changes == null ? List.of() : List.copyOf(changes);
    }

    @Override
    public void onPostInsert(PostInsertEvent event) {
        record(event.getPersister(), event.getId(), Change.Type.INSERT, null, event.getState());
    }

    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        if (recording.get() != null && event.getOldState() == null) {
            throw new IllegalStateException("No previous state for " + event.getPersister().getEntityName()
                    + "#" + event.getId() + "; load entities before changing them");
        }
        record(event.getPersister(), event.getId(), Change.Type.UPDATE, event.getOldState(), event.getState());
    }

    @Override
    public void onPostDelete(PostDeleteEvent event) {
        record(event.getPersister(), event.getId(), Change.Type.DELETE, event.getDeletedState(), null);
    }

    private void record(EntityPersister persister, Object id, Change.Type type, Object[] before, Object[] after) {
        List<Change> changes = recording.get();
        if (changes == null) {
            return;
        }
        String idField = persister.getIdentifierPropertyName();
        changes.add(new Change(entityName(persister), id, type,
                toMap(persister, idField, id, before), toMap(persister, idField, id, after)));
    }

    private Map<String, Object> toMap(EntityPersister persister, String idField, Object id, Object[] state) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (state == null) {
            return values;
        }
        values.put(idField, id);
        String[] names = persister.getPropertyNames();
        for (int i = 0; i < names.length; i++) {
            Object value = state[i];
            if (value instanceof Collection<?> || value instanceof Map<?, ?>) {
                continue;
            }
            if (value != null && entityTypes.contains(Hibernate.getClass(value))) {
                value = persistenceUnitUtil.getIdentifier(value);
            }
            values.put(names[i], value);
        }
        return values;
    }

    private static String entityName(EntityPersister persister) {
        return persister.getJpaEntityName();
    }
}
