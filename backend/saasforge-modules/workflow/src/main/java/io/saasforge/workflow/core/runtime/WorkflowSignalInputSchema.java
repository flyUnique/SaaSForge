package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.graph.WorkflowDataValues;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Supported JSON-schema subset; unsupported constraints are rejected rather than silently ignored. */
public final class WorkflowSignalInputSchema {
    private WorkflowSignalInputSchema() { }

    public static void validateDefinition(Map<String, Object> schema) {
        if (!schema.isEmpty() && !"object".equals(schema.get("type"))) {
            throw new IllegalArgumentException("Signal payload schema must describe an object");
        }
        validateSchema(schema, 0);
    }

    private static void validateSchema(Map<?, ?> schema, int depth) {
        if (depth > 16) { throw new IllegalArgumentException("Signal schema is too deep"); }
        if (schema.isEmpty()) { return; }
        if (!Set.of("type", "properties", "required", "additionalProperties", "items").containsAll(schema.keySet())) {
            throw new IllegalArgumentException("Unsupported signal schema constraint");
        }
        String type = (String) schema.get("type");
        if (!Set.of("string", "number", "integer", "boolean", "object", "array").contains(type)) {
            throw new IllegalArgumentException("Unsupported signal schema type");
        }
        if ("object".equals(type)) {
            Map<?, ?> properties = schema.get("properties") instanceof Map<?, ?> map ? map : Map.of();
            if (schema.containsKey("properties") && !(schema.get("properties") instanceof Map<?, ?>)
                    || schema.containsKey("additionalProperties") && !(schema.get("additionalProperties") instanceof Boolean)) {
                throw new IllegalArgumentException("Invalid signal object schema");
            }
            for (Object value : properties.values()) {
                if (!(value instanceof Map<?, ?> child)) { throw new IllegalArgumentException("Invalid signal property schema"); }
                validateSchema(child, depth + 1);
            }
            if (schema.containsKey("required")) {
                if (!(schema.get("required") instanceof List<?> required) || !properties.keySet().containsAll(required)) {
                    throw new IllegalArgumentException("Signal required fields must be declared");
                }
            }
        } else if (schema.containsKey("properties") || schema.containsKey("required") || schema.containsKey("additionalProperties")) {
            throw new IllegalArgumentException("Object constraints require object type");
        }
        if ("array".equals(type)) {
            if (!(schema.get("items") instanceof Map<?, ?> child)) { throw new IllegalArgumentException("Signal array requires items"); }
            validateSchema(child, depth + 1);
        } else if (schema.containsKey("items")) { throw new IllegalArgumentException("Items require array type"); }
    }

    public static void validatePayload(Map<String, Object> schema, Map<String, Object> payload) {
        validateDefinition(schema);
        validateValue(schema, payload);
    }

    private static void validateValue(Map<?, ?> schema, Object value) {
        if (schema.isEmpty()) { return; }
        String type = (String) schema.get("type");
        WorkflowDataType dataType = switch (type) {
            case "string" -> WorkflowDataType.STRING;
            case "number", "integer" -> WorkflowDataType.NUMBER;
            case "boolean" -> WorkflowDataType.BOOLEAN;
            case "array" -> WorkflowDataType.LIST;
            default -> WorkflowDataType.OBJECT;
        };
        WorkflowDataValues.requireType(value, dataType, null, false);
        if ("integer".equals(type)) { new java.math.BigDecimal(value.toString()).toBigIntegerExact(); }
        if (value instanceof Map<?, ?> object && "object".equals(type)) {
            Map<?, ?> properties = schema.get("properties") instanceof Map<?, ?> map ? map : Map.of();
            List<?> required = schema.get("required") instanceof List<?> list ? list : List.of();
            if (!object.keySet().containsAll(required)) { throw new IllegalArgumentException("Required signal field is missing"); }
            if (Boolean.FALSE.equals(schema.get("additionalProperties")) && !properties.keySet().containsAll(object.keySet())) {
                throw new IllegalArgumentException("Unexpected signal field");
            }
            for (Object key : object.keySet()) {
                if (properties.get(key) instanceof Map<?, ?> child) { validateValue(child, object.get(key)); }
            }
        }
        if (value instanceof List<?> list && "array".equals(type)) {
            for (Object item : list) { validateValue((Map<?, ?>) schema.get("items"), item); }
        }
    }
}
