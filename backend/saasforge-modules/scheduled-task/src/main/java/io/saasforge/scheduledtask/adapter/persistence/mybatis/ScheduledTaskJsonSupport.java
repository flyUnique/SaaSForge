package io.saasforge.scheduledtask.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ScheduledTaskJsonSupport {

    public static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    public static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    public static final TypeReference<Set<String>> STRING_SET_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public ScheduledTaskJsonSupport(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("failed to serialize scheduled task payload", ex);
        }
    }

    public <T> T readJson(String value, TypeReference<T> typeReference, T defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return objectMapper.readValue(value, typeReference);
        } catch (JacksonException ex) {
            throw new IllegalStateException("failed to deserialize scheduled task payload", ex);
        }
    }

    public static Integer seconds(Duration duration) {
        if (duration == null) {
            return null;
        }
        return Math.toIntExact(duration.toSeconds());
    }

    public static Duration duration(Integer seconds) {
        return seconds == null ? null : Duration.ofSeconds(seconds);
    }
}
