package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.condition.WorkflowConditionValues;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Closed wire primitives. Errors are sanitized by the shared wire entry point. */
final class WorkflowCompiledWireValues {
    private WorkflowCompiledWireValues() { }

    static void require(boolean value) {
        if (!value) { throw new IllegalArgumentException("Invalid compiled value"); }
    }
    static Map<String, Object> object(Object raw) {
        require(raw instanceof Map<?, ?>);
        Map<String, Object> result = new LinkedHashMap<>();
        ((Map<?, ?>) raw).forEach((key, value) -> {
            require(key instanceof String);
            result.put((String) key, value);
        });
        return result;
    }
    static Map<String, Object> exact(Object raw, String... keys) {
        Map<String, Object> object = object(raw);
        require(object.keySet().equals(Set.of(keys)));
        return object;
    }
    static Map<String, Object> values(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) { result.put((String) pairs[index], pairs[index + 1]); }
        return result;
    }
    static String text(Object raw) {
        return WorkflowConditionValues.key(raw);
    }
    static String digest(Object raw) {
        String value = text(raw);
        require(value.matches("sha256:[0-9a-f]{64}"));
        return value;
    }
    static boolean bool(Object raw) {
        require(raw instanceof Boolean);
        return (Boolean) raw;
    }
    static List<?> list(Object raw) {
        require(raw instanceof List<?>);
        return (List<?>) raw;
    }
    static List<String> strings(Object raw, boolean sorted) {
        List<String> result = new ArrayList<>();
        for (Object value : list(raw)) {
            String text = text(value);
            if (sorted && !result.isEmpty()) { require(result.getLast().compareTo(text) < 0); }
            result.add(text);
        }
        return List.copyOf(result);
    }
    static int integer(Object value) { return WorkflowConditionValues.integer32(value); }
    static <E extends Enum<E>> E enumeration(Class<E> type, Object value) { return Enum.valueOf(type, text(value)); }
    static <E extends Enum<E>> E nullableEnum(Class<E> type, Object value) {
        return value == null ? null : enumeration(type, value);
    }
}
