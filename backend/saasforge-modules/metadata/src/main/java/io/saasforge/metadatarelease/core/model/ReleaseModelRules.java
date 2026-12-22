package io.saasforge.metadatarelease.core.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class ReleaseModelRules {

    private ReleaseModelRules() {
    }

    static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    static String digest(String value, String field) {
        String digest = required(value, field);
        if (!digest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(field + " must be a lowercase SHA-256 digest");
        }
        return digest;
    }

    static String identity(String value, String field) { return identity(value, field, 256); }

    static String identity(String value, String field, int maximumLength) {
        String identity = required(value, field);
        if (identity.length() > maximumLength || identity.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(field + " is not a valid identity component");
        }
        return identity;
    }

    static Long positive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    static <T> List<T> immutableList(List<T> values, String field) {
        List<T> copy = List.copyOf(Objects.requireNonNull(values, field + " must not be null"));
        if (copy.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException(field + " must not contain null");
        }
        return copy;
    }

    static <K, V> Map<K, V> immutableMap(Map<K, V> values, String field) {
        Objects.requireNonNull(values, field + " must not be null");
        LinkedHashMap<K, V> copy = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (key == null || value == null) {
                throw new IllegalArgumentException(field + " must not contain null");
            }
            copy.put(key, value);
        });
        return Map.copyOf(copy);
    }
}
