package io.saasforge.workflow.core.form;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

public record WorkflowFormField(
        String key,
        WorkflowFormFieldType type,
        WorkflowFormStorage storage,
        String label,
        boolean required,
        WorkflowFormSensitivity sensitivity,
        Integer minLength,
        Integer maxLength,
        BigDecimal minimum,
        BigDecimal maximum,
        Integer decimalScale,
        String formatCode,
        String dictionaryCode,
        List<String> options,
        Object defaultValue,
        List<WorkflowFormCondition> visibleWhen,
        List<WorkflowFormCondition> requiredWhen
) {

    public WorkflowFormField {
        key = requireText(key, "key");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(storage, "storage must not be null");
        label = requireText(label, "label");
        Objects.requireNonNull(sensitivity, "sensitivity must not be null");
        options = options == null ? List.of() : List.copyOf(options);
        defaultValue = WorkflowFormValues.immutableCopy(defaultValue);
        visibleWhen = visibleWhen == null ? List.of() : List.copyOf(visibleWhen);
        requiredWhen = requiredWhen == null ? List.of() : List.copyOf(requiredWhen);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
