package io.saasforge.workflow.core.runtime;

import java.util.List;
import java.util.Map;
import java.util.Objects;

final class WorkflowRuntimeContracts {

    private WorkflowRuntimeContracts() {
    }

    static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    static int requireNonNegative(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must be non-negative");
        }
        return value;
    }

    static <T> List<T> copyList(List<T> value, String name) {
        return List.copyOf(Objects.requireNonNull(value, name + " must not be null"));
    }

    static Map<String, Object> copyMap(Map<String, Object> value, String name) {
        return io.saasforge.common.json.JsonValues.immutableJsonMap(value, name);
    }
}
