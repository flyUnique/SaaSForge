package io.saasforge.workflow.core.form;

import java.util.Objects;

public record WorkflowFormCondition(
        String field,
        WorkflowFormConditionOperator operator,
        Object value
) {

    public WorkflowFormCondition {
        field = requireText(field, "field");
        Objects.requireNonNull(operator, "operator must not be null");
        value = WorkflowFormValues.immutableCopy(value);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
