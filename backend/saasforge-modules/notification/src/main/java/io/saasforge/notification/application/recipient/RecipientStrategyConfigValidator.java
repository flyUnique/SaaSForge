package io.saasforge.notification.application.recipient;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public final class RecipientStrategyConfigValidator {

    public void validate(Map<String, Object> schema, Map<String, Object> payload) {
        validateValue(schema == null ? Map.of() : schema, payload == null ? Map.of() : payload, "configPayload");
    }

    private void validateValue(Map<String, Object> schema, Object value, String path) {
        if (value == null) {
            return;
        }
        String type = stringValue(schema.get("type"));
        if (type != null && !matchesType(type, value)) {
            throw invalid(path + " must be a " + type);
        }
        validateEnum(schema.get("enum"), value, path);
        if ("object".equals(type)) {
            validateObject(schema, castObject(value), path);
        }
        if ("array".equals(type)) {
            validateArray(schema, castArray(value, path), path);
        }
        if ("string".equals(type)) {
            validateString(schema, (String) value, path);
        }
    }

    private void validateObject(Map<String, Object> schema, Map<String, Object> value, String path) {
        for (String required : optionalStringList(schema.get("required"), path + ".required")) {
            if (!value.containsKey(required) || value.get(required) == null) {
                throw invalid(path + "." + required + " is required");
            }
        }
        Map<String, Object> properties = objectValue(schema.get("properties"), path + ".properties");
        boolean additionalProperties = booleanValue(schema.get("additionalProperties"), true, path);
        for (Map.Entry<String, Object> entry : value.entrySet()) {
            Object propertySchema = properties.get(entry.getKey());
            if (propertySchema == null) {
                if (!additionalProperties) {
                    throw invalid(path + "." + entry.getKey() + " is not allowed");
                }
                continue;
            }
            validateValue(objectValue(propertySchema, path + "." + entry.getKey()), entry.getValue(), path + "." + entry.getKey());
        }
    }

    private void validateArray(Map<String, Object> schema, List<?> value, String path) {
        Map<String, Object> itemSchema = objectValue(schema.get("items"), path + ".items");
        if (itemSchema.isEmpty()) {
            return;
        }
        for (int index = 0; index < value.size(); index++) {
            validateValue(itemSchema, value.get(index), path + "[" + index + "]");
        }
    }

    private void validateString(Map<String, Object> schema, String value, String path) {
        String pattern = stringValue(schema.get("pattern"));
        if (pattern == null) {
            return;
        }
        try {
            if (!Pattern.compile(pattern).matcher(value).matches()) {
                throw invalid(path + " format is invalid");
            }
        } catch (PatternSyntaxException exception) {
            throw invalid(path + ".pattern is invalid");
        }
    }

    private static void validateEnum(Object definition, Object value, String path) {
        if (definition == null) {
            return;
        }
        List<String> values = stringList(definition, path + ".enum");
        if (!(value instanceof String text) || !values.contains(text)) {
            throw invalid(path + " is not an allowed value");
        }
    }

    private static boolean matchesType(String type, Object value) {
        return switch (type) {
            case "object" -> value instanceof Map<?, ?>;
            case "array" -> value instanceof List<?>;
            case "string" -> value instanceof String;
            case "boolean" -> value instanceof Boolean;
            case "number" -> value instanceof Number;
            default -> throw invalid("schema type is invalid");
        };
    }

    private static String stringValue(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw invalid("schema value is invalid");
        }
        return text;
    }

    private static List<String> stringList(Object value, String path) {
        if (!(value instanceof List<?> values)) {
            throw invalid(path + " must be an array");
        }
        if (values.stream().anyMatch(item -> !(item instanceof String))) {
            throw invalid(path + " must contain strings");
        }
        return values.stream().map(String.class::cast).toList();
    }

    private static List<String> optionalStringList(Object value, String path) {
        return value == null ? List.of() : stringList(value, path);
    }

    private static boolean booleanValue(Object value, boolean defaultValue, String path) {
        if (value == null) {
            return defaultValue;
        }
        if (!(value instanceof Boolean booleanValue)) {
            throw invalid(path + " must be a boolean");
        }
        return booleanValue;
    }

    private static Map<String, Object> objectValue(Object value, String path) {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> rawMap)) {
            throw invalid(path + " must be an object");
        }
        java.util.LinkedHashMap<String, Object> result = new java.util.LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw invalid(path + " must be an object");
            }
            result.put(key, entry.getValue());
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, Object> castObject(Object value) {
        return objectValue(value, "configPayload");
    }

    private static List<?> castArray(Object value, String path) {
        if (!(value instanceof List<?> values)) {
            throw invalid(path + " must be an array");
        }
        return values;
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(
                ErrorType.BAD_REQUEST,
                "NOTIFICATION_RECIPIENT_STRATEGY_CONFIG_INVALID",
                message
        );
    }
}
