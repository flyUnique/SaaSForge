package io.saasforge.ai.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import java.util.List;
import java.util.Map;

public class AiOutputValidationException extends ApplicationException {

    private final List<AiOutputValidationIssue> validationIssues;

    public AiOutputValidationException() {
        this(List.of());
    }

    public AiOutputValidationException(List<AiOutputValidationIssue> validationIssues) {
        super(ErrorType.BAD_REQUEST, "AI_OUTPUT_SCHEMA_INVALID", "AI output does not match the required schema",
                Map.of("validationIssues", List.copyOf(validationIssues)));
        this.validationIssues = List.copyOf(validationIssues);
    }

    public List<AiOutputValidationIssue> validationIssues() {
        return validationIssues;
    }
}
