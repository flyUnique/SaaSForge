package io.saasforge.workflow.core.template;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Safe public failure: only workflow-owned structured diagnostics, no external Throwable. */
public final class WorkflowTemplateValidationException extends ApplicationException {
    private final WorkflowTemplateValidationResult result;

    public WorkflowTemplateValidationException(List<WorkflowTemplateValidationResult.Error> errors) {
        this(new WorkflowTemplateValidationResult(false, errors));
    }

    public WorkflowTemplateValidationException(WorkflowTemplateValidationResult result) {
        super(ErrorType.BUSINESS, "WORKFLOW_TEMPLATE_INVALID", "Workflow template is invalid",
                Map.of("errors", Objects.requireNonNull(result, "result").errors()), null, false, false);
        if (result.valid()) {
            throw new IllegalArgumentException("Validation failure must contain errors");
        }
        this.result = result;
    }

    public WorkflowTemplateValidationResult result() { return result; }
    public List<WorkflowTemplateValidationResult.Error> errors() { return result.errors(); }
}
