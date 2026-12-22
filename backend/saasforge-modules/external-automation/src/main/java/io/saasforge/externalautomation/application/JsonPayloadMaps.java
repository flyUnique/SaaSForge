package io.saasforge.externalautomation.application;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

final class JsonPayloadMaps {

    private JsonPayloadMaps() {
    }

    static Map<String, Object> copyObject(Map<String, Object> value, String fieldName) {
        Map<String, Object> required = Objects.requireNonNull(value, fieldName + " must not be null");
        if (required.isEmpty()) {
            return Map.of();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(required));
    }
}
