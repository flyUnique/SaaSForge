package io.saasforge.workflow.core.form;

import java.util.List;

public record WorkflowFormSchema(
        String formCode,
        int schemaVersion,
        List<WorkflowFormField> fields
) {

    public WorkflowFormSchema {
        formCode = requireText(formCode, "formCode");
        fields = List.copyOf(fields);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
