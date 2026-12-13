package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.Changeset;
import io.github.alebabo.vetum.core.PolicyViolationException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.util.json.schema.JsonSchemaGenerator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Generates the MCP tools agents see. There is deliberately no tool to approve a changeset:
 * an agent must not be able to sign off on its own writes.
 */
public class AgentTools implements ToolCallbackProvider {

    /**
     * {@link ToolContext} key naming the calling agent. Duplicate detection and the audit trail are per
     * agent; without it every caller counts as the configured {@code vetum.agent-name}.
     */
    public static final String AGENT_CONTEXT_KEY = "vetum.agent";

    /** Optional {@link ToolContext} key naming the agent's session; recorded in the access log. */
    public static final String SESSION_CONTEXT_KEY = "vetum.session";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String READ_REASON = """
            "reason":{"type":"string","description":"Optional: why you need this data; recorded in the access log"}""";

    private static final String ID_SCHEMA = """
            {"type":"object","properties":{"id":{"type":["string","integer"],"description":"Primary key"},%s},"required":["id"]}"""
            .formatted(READ_REASON);

    private final ExposedEntities entities;
    private final EntityAccess access;
    private final EntityManager entityManager;
    private final Vetum vetum;
    private final AgentActions actions;
    private final TransactionTemplate readOnly;
    private final String agentName;
    private final AccessAudit audit;

    AgentTools(ExposedEntities entities, EntityAccess access, EntityManager entityManager, Vetum vetum,
               AgentActions actions, PlatformTransactionManager transactionManager, String agentName,
               AccessAudit audit) {
        this.audit = audit;
        this.entities = entities;
        this.access = access;
        this.entityManager = entityManager;
        this.vetum = vetum;
        this.actions = actions;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.agentName = agentName;
    }

    @Override
    public ToolCallback[] getToolCallbacks() {
        List<ToolCallback> tools = new ArrayList<>();
        tools.add(tool("vetum_describe",
                "Lists the data entities you can access, their fields, and which fields you may change. Call this first.",
                "{\"type\":\"object\",\"properties\":{}}", (args, caller) -> describe()));
        tools.add(tool("vetum_changeset",
                "Shows the status and diff of a changeset you proposed. Status is PENDING until a human approves or rejects it.",
                """
                {"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}""",
                (args, caller) -> changesetView(caller, null, vetum.get(string(args, "id")))));
        for (ExposedEntity type : entities.all()) {
            addEntityTools(tools, type);
        }
        for (AgentActions.Action action : actions.all().values()) {
            tools.add(actionTool(action));
        }
        return tools.toArray(ToolCallback[]::new);
    }

    private ToolCallback actionTool(AgentActions.Action action) {
        String approval = switch (action.annotation().approval()) {
            case ALWAYS -> " Always waits for human approval.";
            case IF_CRITICAL -> " Waits for human approval if it changes critical data, otherwise applies at once.";
            case NEVER -> " Applies at once.";
        };
        ObjectNode schema = (ObjectNode) JSON.readTree(JsonSchemaGenerator.generateForMethodInput(action.method()));
        ObjectNode properties = schema.get("properties") instanceof ObjectNode existing
                ? existing : schema.putObject("properties");
        properties.putObject("reason").put("type", "string")
                .put("description", "Why, in one sentence, for the reviewer");
        properties.putObject("requestId").put("type", "string")
                .put("description", "Optional idempotency key; retrying with the same key never runs the action twice");
        JsonNode required = schema.get("required");
        (required instanceof ArrayNode array ? array : schema.putArray("required")).add("reason");
        return tool(action.name(), action.annotation().description() + approval, JSON.writeValueAsString(schema),
                (args, caller) -> {
                    String reason = string(args, "reason");
                    Vetum.Proposal proposal = vetum.proposeAction(caller.agent(), reason, action.name(),
                            args, args.get("requestId") == null ? null : args.get("requestId").toString());
                    Map<String, Object> view = changesetView(caller, reason, proposal.changeset());
                    if (proposal.duplicate()) {
                        view.put("duplicate", true);
                        view.put("note", "You already sent this exact request (status "
                                + proposal.changeset().status() + "), so nothing ran again. If you really want it "
                                + "done a second time, call again with a new requestId.");
                    }
                    return view;
                });
    }

    private void addEntityTools(List<ToolCallback> tools, ExposedEntity type) {
        String p = type.toolPrefix();
        String what = type.name() + (type.description().isBlank() ? "" : " (" + type.description() + ")");
        tools.add(tool(p + "_get", "Gets one " + what + " by id.", ID_SCHEMA,
                (args, caller) -> inReadTransaction(() -> get(caller, type, args))));
        tools.add(tool(p + "_list",
                "Lists " + what + " rows ordered by id, at most " + type.maxResults()
                        + " per call. Filters are exact matches on field values.",
                """
                {"type":"object","properties":{
                  "filters":{"type":"object","description":"field name -> exact value"},
                  "limit":{"type":"integer","minimum":1},
                  "offset":{"type":"integer","minimum":0},%s}}""".formatted(READ_REASON),
                (args, caller) -> inReadTransaction(() -> list(caller, type, args))));
        if (!type.writes()) {
            return;
        }
        String review = " Nothing is written yet: this returns a changeset that a human must approve.";
        tools.add(tool(p + "_propose_update", "Proposes changing fields of one " + what + "." + review,
                """
                {"type":"object","properties":{
                  "id":{"type":["string","integer"]},
                  "changes":{"type":"object","description":"field name -> new value"},
                  "reason":{"type":"string","description":"Why, in one sentence, for the reviewer"}},
                 "required":["id","changes","reason"]}""",
                (args, caller) -> propose(caller, string(args, "reason"), em -> {
                    Object entity = find(type, args.get("id"));
                    writeFields(type, entity, map(args, "changes"));
                })));
        tools.add(tool(p + "_propose_create", "Proposes creating a new " + what + "." + review,
                """
                {"type":"object","properties":{
                  "values":{"type":"object","description":"field name -> value"},
                  "reason":{"type":"string"}},
                 "required":["values","reason"]}""",
                (args, caller) -> propose(caller, string(args, "reason"), em -> {
                    Object entity = org.springframework.beans.BeanUtils.instantiateClass(type.javaType());
                    writeFields(type, entity, map(args, "values"));
                    em.persist(entity);
                })));
        tools.add(tool(p + "_propose_delete", "Proposes deleting one " + what + "." + review,
                """
                {"type":"object","properties":{
                  "id":{"type":["string","integer"]},
                  "reason":{"type":"string"}},
                 "required":["id","reason"]}""",
                (args, caller) -> propose(caller, string(args, "reason"), em -> em.remove(find(type, args.get("id"))))));
    }

    private Map<String, Object> describe() {
        List<Map<String, Object>> described = new ArrayList<>();
        for (ExposedEntity type : entities.all()) {
            List<Map<String, Object>> fields = new ArrayList<>();
            for (ExposedEntity.Field field : type.fields().values()) {
                if (type.policy().hidden().contains(field.name())) {
                    continue;
                }
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("name", field.name());
                f.put("type", field.association() != null
                        ? "id of " + entities.byType(field.association()).map(ExposedEntity::name)
                                .orElse(field.association().getSimpleName())
                        : field.javaType().getSimpleName());
                f.put("masked", type.policy().masked().contains(field.name()));
                f.put("writable", type.writes() && isWritable(type, field.name()));
                fields.add(f);
            }
            Map<String, Object> entity = new LinkedHashMap<>();
            entity.put("entity", type.name());
            entity.put("toolPrefix", type.toolPrefix());
            entity.put("description", type.description());
            entity.put("writes", type.writes());
            entity.put("fields", fields);
            described.add(entity);
        }
        return Map.of("entities", described);
    }

    private Map<String, Object> get(AccessAudit.Caller caller, ExposedEntity type, Map<String, Object> args) {
        Map<String, Object> values = access.read(type, find(type, args.get("id")));
        audit.rowSent(caller, optional(args, "reason"), type, values);
        return type.policy().redact(values);
    }

    private Map<String, Object> list(AccessAudit.Caller caller, ExposedEntity type, Map<String, Object> args) {
        int limit = Math.min(intArg(args, "limit", type.maxResults()), type.maxResults());
        int offset = Math.max(intArg(args, "offset", 0), 0);
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Object> query = cb.createQuery();
        @SuppressWarnings("unchecked")
        Root<Object> root = (Root<Object>) query.from(type.javaType());
        List<Predicate> predicates = new ArrayList<>();
        Map<String, Object> filters = args.containsKey("filters") ? map(args, "filters") : Map.of();
        filters.forEach((field, value) -> {
            ExposedEntity.Field f = field(type, field);
            type.policy().checkFilterable(field);
            Path<Object> path = root.get(field);
            if (f.association() != null) {
                ExposedEntity target = entities.byType(f.association()).orElseThrow(() ->
                        new PolicyViolationException("Cannot filter on '" + field + "'"));
                path = path.get(target.idField());
                predicates.add(value == null ? cb.isNull(path) : cb.equal(path, access.convertId(target, value)));
            } else {
                predicates.add(value == null ? cb.isNull(path) : cb.equal(path, access.convert(value, f.javaType())));
            }
        });
        query.select(root).where(predicates.toArray(Predicate[]::new)).orderBy(cb.asc(root.get(type.idField())));
        List<Object> rows = entityManager.createQuery(query).setFirstResult(offset).setMaxResults(limit + 1)
                .getResultList();
        List<Map<String, Object>> view = new ArrayList<>();
        for (Object row : rows.subList(0, Math.min(limit, rows.size()))) {
            Map<String, Object> values = access.read(type, row);
            audit.rowSent(caller, optional(args, "reason"), type, values);
            view.add(type.policy().redact(values));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", view);
        result.put("hasMore", rows.size() > limit);
        result.put("nextOffset", rows.size() > limit ? offset + limit : null);
        return result;
    }

    private Map<String, Object> propose(AccessAudit.Caller caller, String reason,
                                        java.util.function.Consumer<EntityManager> work) {
        return changesetView(caller, reason, vetum.propose(caller.agent(), reason, work));
    }

    private Map<String, Object> changesetView(AccessAudit.Caller caller, String reason, Changeset changeset) {
        audit.diffSent(caller, reason, changeset);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("changesetId", changeset.id());
        view.put("status", changeset.status().name());
        view.put("diff", vetum.agentDiff(changeset));
        if (changeset.note() != null) {
            view.put("note", changeset.note());
        }
        if (changeset.status() == Changeset.Status.PENDING) {
            view.put("next", "A human reviews this changeset. You cannot approve it yourself; "
                    + "check back with vetum_changeset.");
        }
        return view;
    }

    private void writeFields(ExposedEntity type, Object entity, Map<String, Object> values) {
        if (values.isEmpty()) {
            throw new PolicyViolationException("No fields given");
        }
        values.forEach((field, value) -> {
            field(type, field);
            if (!isWritable(type, field)) {
                throw new PolicyViolationException("Field '" + field + "' is not writable by agents");
            }
            access.write(type, entity, field, value);
        });
    }

    private boolean isWritable(ExposedEntity type, String field) {
        if (type.isSystemField(field)) {
            return false;
        }
        try {
            type.policy().checkWritable(field);
            return true;
        } catch (PolicyViolationException e) {
            return false;
        }
    }

    private Object find(ExposedEntity type, Object rawId) {
        if (rawId == null) {
            throw new PolicyViolationException("Missing id");
        }
        Object entity = entityManager.find(type.javaType(), access.convertId(type, rawId));
        if (entity == null) {
            throw new PolicyViolationException(type.name() + " with id " + rawId + " does not exist");
        }
        return entity;
    }

    private ExposedEntity.Field field(ExposedEntity type, String name) {
        ExposedEntity.Field field = type.fields().get(name);
        if (field == null || type.policy().hidden().contains(name)) {
            throw new PolicyViolationException("Unknown field '" + name + "' on " + type.name()
                    + "; call vetum_describe for the field list");
        }
        return field;
    }

    private <T> T inReadTransaction(java.util.function.Supplier<T> work) {
        return readOnly.execute(status -> work.get());
    }

    private ToolCallback tool(String name, String description, String schema,
                              BiFunction<Map<String, Object>, AccessAudit.Caller, Object> handler) {
        ToolDefinition definition = ToolDefinition.builder()
                .name(name).description(description).inputSchema(schema).build();
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return definition;
            }

            @Override
            public String call(String input) {
                return call(input, null);
            }

            @Override
            public String call(String input, ToolContext toolContext) {
                Map<String, Object> context = toolContext == null ? Map.of() : toolContext.getContext();
                Object agent = context.get(AGENT_CONTEXT_KEY);
                Object session = context.get(SESSION_CONTEXT_KEY);
                AccessAudit.Caller caller = new AccessAudit.Caller(agent == null ? agentName : agent.toString(),
                        session == null ? null : session.toString(), name);
                try {
                    Map<String, Object> args = input == null || input.isBlank()
                            ? Map.of()
                            : JSON.readValue(input, new TypeReference<Map<String, Object>>() { });
                    return JSON.writeValueAsString(handler.apply(args, caller));
                } catch (PolicyViolationException | IllegalArgumentException | IllegalStateException
                         | java.util.NoSuchElementException | JacksonException e) {
                    // Expected refusals go back to the agent so it can correct itself
                    return JSON.writeValueAsString(Map.of("error", String.valueOf(e.getMessage())));
                }
            }
        };
    }

    private static String string(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            throw new PolicyViolationException("Missing '" + key + "'");
        }
        return value.toString();
    }

    private static String optional(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : value.toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> args, String key) {
        if (!(args.get(key) instanceof Map<?, ?> value)) {
            throw new PolicyViolationException("'" + key + "' must be an object");
        }
        return (Map<String, Object>) value;
    }

    private static int intArg(Map<String, Object> args, String key, int fallback) {
        return args.get(key) instanceof Number number ? number.intValue() : fallback;
    }
}
