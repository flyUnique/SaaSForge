package io.saasforge.esign.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class JsonSnapshot {

    private JsonSnapshot() {
    }

    public static Map<String, Object> freezeMap(Map<String, Object> value, String message) {
        Objects.requireNonNull(value, message);
        return freezeMapValue(value);
    }

    public static List<Map<String, Object>> freezeMaps(List<Map<String, Object>> value, String message) {
        Objects.requireNonNull(value, message);
        List<Map<String, Object>> frozen = new ArrayList<>();
        for (Map<String, Object> map : value) {
            frozen.add(freezeMap(map, "snapshot map must not be null"));
        }
        return Collections.unmodifiableList(frozen);
    }

    private static Map<String, Object> freezeMapValue(Map<?, ?> value) {
        Map<String, Object> frozen = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : value.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("snapshot map keys must be strings");
            }
            frozen.put(key, freezeValue(entry.getValue()));
        }
        return Collections.unmodifiableMap(frozen);
    }

    private static Object freezeValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            return freezeMapValue(map);
        }
        if (value instanceof List<?> list) {
            List<Object> frozen = new ArrayList<>();
            for (Object item : list) {
                frozen.add(freezeValue(item));
            }
            return Collections.unmodifiableList(frozen);
        }
        return value;
    }
}
