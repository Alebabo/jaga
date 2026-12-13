package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.AccessLog;
import io.github.alebabo.vetum.core.AccessLogged;
import io.github.alebabo.vetum.core.Change;
import io.github.alebabo.vetum.core.Changeset;
import io.github.alebabo.vetum.core.FieldPolicy;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import java.lang.reflect.Field;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Logs {@link AccessLogged} fields at the point Vetum hands data to an agent, so the log shows what
 * the agent actually received: rows from read tools and values in changeset diffs. Hidden fields are
 * never sent and not logged; masked ones are logged as withheld.
 */
class AccessAudit {

    /** Who is asking: agent, optional session, and the tool being called. */
    record Caller(String agent, String session, String tool) {
    }

    /** entity name -> field -> why reads are logged */
    private final Map<String, Map<String, String>> fields = new LinkedHashMap<>();
    private final ExposedEntities entities;
    private final AccessLog log;
    private final Clock clock;

    AccessAudit(EntityManagerFactory entityManagerFactory, ExposedEntities entities, AccessLog log, Clock clock) {
        this.entities = entities;
        this.log = log;
        this.clock = clock;
        for (EntityType<?> entity : entityManagerFactory.getMetamodel().getEntities()) {
            for (Attribute<?, ?> attribute : entity.getAttributes()) {
                if (attribute.getJavaMember() instanceof Field field && field.isAnnotationPresent(AccessLogged.class)) {
                    this.fields.computeIfAbsent(entity.getName(), k -> new LinkedHashMap<>())
                            .put(attribute.getName(), field.getAnnotation(AccessLogged.class).value());
                }
            }
        }
    }

    /** A row returned by a read tool; {@code values} are the unredacted field values. */
    void rowSent(Caller caller, String reason, ExposedEntity type, Map<String, Object> values) {
        fields.getOrDefault(type.name(), Map.of()).forEach((field, why) ->
                record(caller, reason, type.name(), values.get(type.idField()), field, type.policy(), why));
    }

    /** A changeset diff shown to the agent: logged fields among the changed ones. */
    void diffSent(Caller caller, String reason, Changeset changeset) {
        for (Change change : changeset.changes()) {
            Map<String, String> logged = fields.get(change.entity());
            if (logged == null) {
                continue;
            }
            // Entities not exposed to agents are fully masked in the agent's diff
            FieldPolicy policy = entities.find(change.entity()).map(ExposedEntity::policy)
                    .orElse(new FieldPolicy(logged.keySet(), Set.of(), Set.of()));
            for (String field : change.changedFields()) {
                if (logged.containsKey(field)) {
                    record(caller, reason, change.entity(), change.id(), field, policy, logged.get(field));
                }
            }
        }
    }

    private void record(Caller caller, String reason, String entity, Object id, String field, FieldPolicy policy,
                        String why) {
        if (policy.hidden().contains(field)) {
            return;
        }
        log.record(new AccessLog.Entry(clock.instant(), AccessLog.Event.READ, caller.agent(), caller.session(),
                caller.tool(), reason, entity, id, field, policy.masked().contains(field), why));
    }
}
