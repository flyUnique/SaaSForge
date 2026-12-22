package io.saasforge.workflow.core.form;

public record WorkflowFormFieldError(String field, String code, String message) {

    public WorkflowFormFieldError {
        field = requireText(field, "field");
        code = requireText(code, "code");
        message = requireText(message, "message");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
