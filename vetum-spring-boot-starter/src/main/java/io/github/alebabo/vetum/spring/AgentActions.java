package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.AgentAction;
import io.github.alebabo.vetum.core.PolicyViolationException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Finds {@link AgentAction} methods on Spring beans and invokes them through the bean's proxy,
 * so {@code @Transactional} and other advice apply as in normal calls.
 */
public class AgentActions {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private final ApplicationContext context;
    private volatile Map<String, Action> actions;

    public AgentActions(ApplicationContext context) {
        this.context = context;
    }

    public record Action(String name, AgentAction annotation, String beanName, Method method, Method undo) {
    }

    public Map<String, Action> all() {
        Map<String, Action> found = actions;
        if (found == null) {
            synchronized (this) {
                if (actions == null) {
                    actions = scan();
                }
                found = actions;
            }
        }
        return found;
    }

    public Action get(String name) {
        Action action = all().get(name);
        if (action == null) {
            throw new PolicyViolationException("Unknown action '" + name + "'");
        }
        return action;
    }

    /**
     * Canonical JSON of the arguments, used for retry detection and hashing: only the method's parameters,
     * each converted to its declared type, keys sorted, decimals without trailing zeros. So {@code 150},
     * {@code 150.0} and {@code "150.00"} for a {@code BigDecimal} parameter all give the same result.
     */
    public String canonicalArguments(Action action, Map<String, Object> arguments) {
        ObjectNode canonical = JSON.createObjectNode();
        Parameter[] parameters = action.method().getParameters().clone();
        Arrays.sort(parameters, Comparator.comparing(Parameter::getName));
        for (Parameter parameter : parameters) {
            Object raw = arguments.get(parameter.getName());
            canonical.set(parameter.getName(), raw == null
                    ? JsonNodeFactory.instance.nullNode()
                    : normalize(JSON.valueToTree(convert(parameter, raw))));
        }
        return JSON.writeValueAsString(canonical);
    }

    private static Object convert(Parameter parameter, Object raw) {
        JavaType type = JSON.getTypeFactory().constructType(parameter.getParameterizedType());
        try {
            return JSON.convertValue(raw, type);
        } catch (RuntimeException e) {
            throw new PolicyViolationException("Argument '" + parameter.getName() + "' must be "
                    + parameter.getType().getSimpleName());
        }
    }

    private static JsonNode normalize(JsonNode node) {
        if (node.isFloatingPointNumber()) {
            return JsonNodeFactory.instance.numberNode(node.decimalValue().stripTrailingZeros());
        }
        if (node instanceof ObjectNode object) {
            ObjectNode sorted = JsonNodeFactory.instance.objectNode();
            new TreeMap<>(object.propertyStream().collect(
                    java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)))
                    .forEach((name, value) -> sorted.set(name, normalize(value)));
            return sorted;
        }
        if (node instanceof ArrayNode array) {
            ArrayNode normalized = JsonNodeFactory.instance.arrayNode();
            array.forEach(element -> normalized.add(normalize(element)));
            return normalized;
        }
        return node;
    }

    public Object invoke(Action action, String canonicalArguments) {
        return invoke(action.beanName(), action.method(), canonicalArguments);
    }

    public Object invokeUndo(Action action, String canonicalArguments) {
        return invoke(action.beanName(), action.undo(), canonicalArguments);
    }

    private Object invoke(String beanName, Method method, String canonicalArguments) {
        Object bean = context.getBean(beanName);
        Map<String, Object> arguments = JSON.readValue(canonicalArguments, new TypeReference<Map<String, Object>>() { });
        Parameter[] parameters = method.getParameters();
        Object[] values = new Object[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            Object raw = arguments.get(parameters[i].getName());
            if (raw == null) {
                throw new PolicyViolationException("Missing argument '" + parameters[i].getName() + "'");
            }
            values[i] = convert(parameters[i], raw);
        }
        Method invocable = AopUtils.selectInvocableMethod(method, bean.getClass());
        try {
            return invocable.invoke(bean, values);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Action> scan() {
        Map<String, Action> found = new LinkedHashMap<>();
        for (String beanName : context.getBeanDefinitionNames()) {
            Class<?> type = context.getType(beanName, false);
            if (type == null) {
                continue;
            }
            Class<?> userClass = ClassUtils.getUserClass(type);
            Map<Method, AgentAction> methods = MethodIntrospector.selectMethods(userClass,
                    (MethodIntrospector.MetadataLookup<AgentAction>) method ->
                            AnnotatedElementUtils.findMergedAnnotation(method, AgentAction.class));
            methods.forEach((method, annotation) -> {
                String name = annotation.name().isBlank()
                        ? ExposedEntities.snakeCase(method.getName()) : annotation.name();
                Method undo = annotation.undo().isBlank() ? null : Arrays.stream(userClass.getMethods())
                        .filter(m -> m.getName().equals(annotation.undo())
                                && Arrays.equals(m.getParameterTypes(), method.getParameterTypes()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException(userClass.getSimpleName() + "." + method.getName()
                                + ": undo method '" + annotation.undo() + "' with the same parameters not found"));
                if (found.put(name, new Action(name, annotation, beanName, method, undo)) != null) {
                    throw new IllegalStateException("Two @AgentAction methods are named '" + name + "'");
                }
            });
        }
        return found;
    }
}
