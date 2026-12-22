package io.saasforge.workflow.core.graph;

import io.saasforge.common.json.JsonValues;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed data operations shared by compiled mappings and END outputs. */
public final class WorkflowDataValues {
    private WorkflowDataValues() { }

    public static Object read(Map<String, Object> input, List<String> segments, boolean required) {
        Object value = input;
        for (String segment : segments) {
            if (!(value instanceof Map<?, ?> object) || !object.containsKey(segment)) {
                if (required) { throw new IllegalArgumentException("Required workflow input field is missing"); }
                return null;
            }
            value = object.get(segment);
        }
        return value;
    }

    public static void requireType(Object value, WorkflowDataType type, WorkflowDataType elementType, boolean nullable) {
        if (value == null) {
            if (!nullable) { throw new IllegalArgumentException("Workflow data value must not be null"); }
            return;
        }
        boolean valid = switch (type) {
            case STRING -> value instanceof String;
            case NUMBER -> value instanceof Number;
            case BOOLEAN -> value instanceof Boolean;
            case OBJECT -> value instanceof Map<?, ?>;
            case LIST -> value instanceof List<?>;
        };
        if (!valid) { throw new IllegalArgumentException("Workflow data value does not match declared type"); }
        if (type == WorkflowDataType.LIST && elementType != null) {
            for (Object item : (List<?>) value) { requireType(item, elementType, null, false); }
        }
        JsonValues.immutableJsonMap(Map.of("value", value), "value");
    }

    public static Map<String, Object> map(WorkflowEdgeInputMapping mapping, Map<String, Object> input) {
        if (mapping.mode() == WorkflowEdgeInputMapping.Mode.PASSTHROUGH) { return input; }
        Map<String, Object> output = new LinkedHashMap<>();
        for (WorkflowEdgeInputMapping.Entry entry : mapping.entries()) {
            Object value = read(input, entry.sourceSegments(), entry.required());
            requireType(value, entry.targetType(), entry.targetElementType(), entry.targetNullable());
            put(output, entry.targetSegments(), value);
        }
        return JsonValues.immutableJsonMap(output, "mapped output");
    }

    @SuppressWarnings("unchecked")
    private static void put(Map<String, Object> output, List<String> segments, Object value) {
        Map<String, Object> current = output;
        for (String segment : segments.subList(0, segments.size() - 1)) {
            current = (Map<String, Object>) current.computeIfAbsent(segment, ignored -> new LinkedHashMap<String, Object>());
        }
        current.put(segments.getLast(), value);
    }
}
