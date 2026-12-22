package io.saasforge.sharelink.domain;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

public final class ResourceShareExtensionPayloads {

    public static final int MAX_SERIALIZED_BYTES = 8192;

    private static final Pattern TOP_LEVEL_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private ResourceShareExtensionPayloads() {
    }

    public static Map<String, Object> normalize(Map<String, Object> payload) {
        Map<String, Object> normalized = normalizeObject(payload == null ? Map.of() : payload, true);
        ensureSerializedSize(normalized);
        return normalized;
    }

    public static String toJson(Map<String, Object> payload) {
        Map<String, Object> normalized = normalize(payload);
        try {
            return OBJECT_MAPPER.writeValueAsString(normalized);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("resource share extension payload is not JSON serializable", exception);
        }
    }

    public static Map<String, Object> fromJson(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return normalize(OBJECT_MAPPER.readValue(json, MAP_TYPE));
        } catch (JacksonException exception) {
            throw new IllegalStateException("resource share extension payload is not valid JSON object", exception);
        }
    }

    private static Map<String, Object> normalizeObject(Map<?, ?> source, boolean topLevel) {
        Objects.requireNonNull(source, "payload must not be null");
        LinkedHashMap<String, Object> target = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("resource share extension payload keys must be strings");
            }
            if (topLevel && !TOP_LEVEL_KEY.matcher(key).matches()) {
                throw new IllegalArgumentException("resource share extension payload top-level key is invalid");
            }
            if (!topLevel && (key.isBlank() || key.length() > 128)) {
                throw new IllegalArgumentException("resource share extension payload nested key is invalid");
            }
            target.put(key, normalizeValue(entry.getValue()));
        }
        return Collections.unmodifiableMap(target);
    }

    private static Object normalizeValue(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean
                || value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte
                || value instanceof BigInteger || value instanceof BigDecimal) {
            return value;
        }
        if (value instanceof Float floatValue) {
            if (!Float.isFinite(floatValue)) {
                throw new IllegalArgumentException("resource share extension payload number must be finite");
            }
            return floatValue.doubleValue();
        }
        if (value instanceof Double doubleValue) {
            if (!Double.isFinite(doubleValue)) {
                throw new IllegalArgumentException("resource share extension payload number must be finite");
            }
            return doubleValue;
        }
        if (value instanceof Map<?, ?> nestedMap) {
            return normalizeObject(nestedMap, false);
        }
        if (value instanceof Collection<?> collection) {
            List<Object> values = new ArrayList<>(collection.size());
            for (Object item : collection) {
                values.add(normalizeValue(item));
            }
            return Collections.unmodifiableList(values);
        }
        throw new IllegalArgumentException("resource share extension payload contains unsupported value");
    }

    private static void ensureSerializedSize(Map<String, Object> payload) {
        try {
            int bytes = OBJECT_MAPPER.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_SERIALIZED_BYTES) {
                throw new IllegalArgumentException("resource share extension payload is too large");
            }
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("resource share extension payload is not JSON serializable", exception);
        }
    }
}
