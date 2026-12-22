package io.saasforge.messaging.core;

import java.util.Map;

public record MessageDestination(Map<String, String> values) {

    public MessageDestination {
        values = Map.copyOf(values);
    }

    public String require(String key) {
        String value = values.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("missing message destination key " + key);
        }
        return value;
    }
}
