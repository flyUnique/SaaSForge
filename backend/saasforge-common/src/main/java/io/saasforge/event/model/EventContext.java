package io.saasforge.event.model;

import java.util.Map;

public record EventContext(Map<String, String> values) {

    public EventContext {
        values = Map.copyOf(values);
    }

    public static EventContext empty() {
        return new EventContext(Map.of());
    }

    public static EventContext of(String key, String value) {
        return new EventContext(Map.of(key, value));
    }
}
