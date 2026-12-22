package io.saasforge.workflow.core.form;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class WorkflowFormValues {

    private WorkflowFormValues() {
    }

    static Object immutableCopy(Object value) {
        if (value instanceof Map<?, ?> rawMap) {
            Map<String, Object> copy = new LinkedHashMap<>();
            rawMap.forEach((key, item) -> {
                if (!(key instanceof String stringKey)) {
                    throw new IllegalArgumentException("map keys must be strings");
                }
                copy.put(stringKey, immutableCopy(item));
            });
            return Map.copyOf(copy);
        }
        if (value instanceof List<?> list) {
            return list.stream().map(WorkflowFormValues::immutableCopy).toList();
        }
        return value;
    }
}
