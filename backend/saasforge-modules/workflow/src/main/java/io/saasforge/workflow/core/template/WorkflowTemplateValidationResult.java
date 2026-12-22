package io.saasforge.workflow.core.template;

import java.util.List;
import java.util.Objects;

public record WorkflowTemplateValidationResult(
        boolean valid,
        List<Error> errors
) {

    public WorkflowTemplateValidationResult {
        errors = List.copyOf(Objects.requireNonNull(errors, "errors must not be null"));
        if (valid != errors.isEmpty()) {
            throw new IllegalArgumentException("Validation status must match errors");
        }
    }

    public static WorkflowTemplateValidationResult success() {
        return new WorkflowTemplateValidationResult(true, List.of());
    }

    public static WorkflowTemplateValidationResult invalid(String code, String message) {
        return new WorkflowTemplateValidationResult(false, List.of(new Error(code, message, null, null, null)));
    }

    public record Error(
            String code,
            String message,
            String nodeKey,
            String edgeKey,
            String field,
            String ruleKey,
            String jsonPointer,
            Integer line,
            Integer column
    ) {
        public Error {
            if ((line == null) != (column == null) || line != null && (line <= 0 || column <= 0)) {
                throw new IllegalArgumentException("Invalid validation coordinates");
            }
        }

        public Error(String code, String message, String nodeKey, String edgeKey, String field) {
            this(code, message, nodeKey, edgeKey, field, null, null, null, null);
        }
    }
}
