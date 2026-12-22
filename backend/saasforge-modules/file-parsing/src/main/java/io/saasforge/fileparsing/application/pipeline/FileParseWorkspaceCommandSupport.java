package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class FileParseWorkspaceCommandSupport {

    private FileParseWorkspaceCommandSupport() {
    }

    static Long requireId(Long value, String fieldName) {
        Long id = Objects.requireNonNull(value, fieldName + " must not be null");
        if (id < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return id;
    }

    static Long optionalId(Long value, String fieldName) {
        if (value == null) {
            return null;
        }
        return requireId(value, fieldName);
    }

    static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    static String optionalText(String value, String fieldName) {
        if (value == null) {
            return null;
        }
        return requireText(value, fieldName);
    }

    static int requireNonNegative(int value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
        return value;
    }

    static long requireNonNegative(long value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
        return value;
    }

    static Integer optionalPositive(Integer value, String fieldName) {
        if (value != null && value < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    static Map<String, Object> safeMap(Map<String, Object> value) {
        return value == null ? Map.of() : Map.copyOf(value);
    }

    static <T> List<T> safeList(List<T> value, String fieldName) {
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " must not be null");
        }
        return List.copyOf(value);
    }

    static JsonNode safeJson(JsonNode value) {
        return value == null ? null : value.deepCopy();
    }

    static Instant requireInstant(Instant value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }
}
