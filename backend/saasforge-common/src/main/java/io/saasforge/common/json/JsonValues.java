package io.saasforge.common.json;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class JsonValues {

    private static final int MAX_DEPTH = 64;

    private JsonValues() {
    }

    public static Map<String, Object> immutableMap(Map<?, ?> value, String name) {
        Map<?, ?> requiredValue = Objects.requireNonNull(value, name + " must not be null");
        Map<String, Object> copied = new LinkedHashMap<>();
        requiredValue.forEach((key, item) -> {
            if (!(key instanceof String stringKey)) {
                throw new IllegalArgumentException("JSON object keys must be strings");
            }
            copied.put(stringKey, immutableValue(item));
        });
        return Collections.unmodifiableMap(copied);
    }

    public static Map<String, Object> immutableJsonMap(Map<?, ?> value, String name) {
        Map<?, ?> requiredValue = Objects.requireNonNull(value, name + " must not be null");
        return immutableJsonMap(requiredValue, name, 0, new IdentityHashMap<>());
    }

    public static String requireValidUtf16(String value, String name) {
        String requiredValue = Objects.requireNonNull(value, name + " must not be null");
        for (int index = 0; index < requiredValue.length(); index++) {
            char current = requiredValue.charAt(index);
            if (Character.isHighSurrogate(current)) {
                if (index + 1 >= requiredValue.length()
                        || !Character.isLowSurrogate(requiredValue.charAt(index + 1))) {
                    throw new IllegalArgumentException(name + " must not contain unpaired UTF-16 surrogates");
                }
                index++;
            } else if (Character.isLowSurrogate(current)) {
                throw new IllegalArgumentException(name + " must not contain unpaired UTF-16 surrogates");
            }
        }
        return requiredValue;
    }

    private static Map<String, Object> immutableJsonMap(
            Map<?, ?> value,
            String name,
            int depth,
            IdentityHashMap<Object, Boolean> active
    ) {
        requireDepth(depth, name);
        enterContainer(value, name, active);
        Map<String, Object> copied = new LinkedHashMap<>();
        try {
            for (Map.Entry<?, ?> entry : value.entrySet()) {
                if (!(entry.getKey() instanceof String stringKey)) {
                    throw new IllegalArgumentException("JSON object keys must be strings");
                }
                requireValidUtf16(stringKey, "JSON object key");
                copied.put(stringKey, immutableJsonValue(entry.getValue(), depth + 1, active));
            }
            return Collections.unmodifiableMap(copied);
        } finally {
            active.remove(value);
        }
    }

    private static Object immutableJsonValue(
            Object value,
            int depth,
            IdentityHashMap<Object, Boolean> active
    ) {
        requireDepth(depth, "JSON value");
        if (value == null || value.getClass() == Boolean.class) {
            return value;
        }
        if (value.getClass() == String.class) {
            return requireValidUtf16((String) value, "JSON string value");
        }
        if (isSupportedNumber(value)) {
            requireFinite((Number) value);
            return value;
        }
        if (value instanceof tools.jackson.databind.JsonNode node) {
            if (node.isNull()) return null;
            if (node.isTextual()) return immutableJsonValue(node.textValue(), depth, active);
            if (node.isBoolean()) return node.booleanValue();
            if (node.isNumber()) return immutableJsonValue(node.numberValue(), depth, active);
            if (node.isObject() || node.isArray()) {
                enterContainer(node, "JSON tree", active);
                try {
                    if (node.isObject()) {
                        Map<String, Object> values = new LinkedHashMap<>();
                        node.properties().forEach(entry -> values.put(entry.getKey(), entry.getValue()));
                        return immutableJsonMap(values, "JSON tree object", depth, active);
                    }
                    List<Object> values = new ArrayList<>(node.size());
                    node.forEach(values::add);
                    return immutableJsonValue(values, depth, active);
                } finally {
                    active.remove(node);
                }
            }
            throw new IllegalArgumentException("Unsupported JSON tree value: " + node.getNodeType());
        }
        if (value instanceof Map<?, ?> map) {
            return immutableJsonMap(map, "nested JSON object", depth, active);
        }
        if (value instanceof List<?> list) {
            enterContainer(value, "JSON list", active);
            List<Object> copied = new ArrayList<>(list.size());
            try {
                for (Object item : list) {
                    copied.add(immutableJsonValue(item, depth + 1, active));
                }
                return Collections.unmodifiableList(copied);
            } finally {
                active.remove(value);
            }
        }
        throw new IllegalArgumentException("Unsupported JSON value: " + value.getClass().getName());
    }

    private static Object immutableValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return immutableMap(map, "nested JSON object");
        }
        if (value instanceof List<?> list) {
            List<Object> copied = new ArrayList<>(list.size());
            list.forEach(item -> copied.add(immutableValue(item)));
            return Collections.unmodifiableList(copied);
        }
        return value;
    }

    private static void requireDepth(int depth, String name) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException(name + " exceeds maximum JSON depth");
        }
    }

    private static void enterContainer(
            Object value,
            String name,
            IdentityHashMap<Object, Boolean> active
    ) {
        if (active.put(value, Boolean.TRUE) != null) {
            throw new IllegalArgumentException(name + " must not contain cycles");
        }
    }

    private static boolean isSupportedNumber(Object value) {
        Class<?> type = value.getClass();
        return type == Byte.class
                || type == Short.class
                || type == Integer.class
                || type == Long.class
                || type == BigInteger.class
                || type == BigDecimal.class
                || type == Float.class
                || type == Double.class;
    }

    private static void requireFinite(Number number) {
        if (number instanceof Double doubleValue && !Double.isFinite(doubleValue)) {
            throw new IllegalArgumentException("JSON numbers must be finite");
        }
        if (number instanceof Float floatValue && !Float.isFinite(floatValue)) {
            throw new IllegalArgumentException("JSON numbers must be finite");
        }
    }
}
