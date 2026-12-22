package io.saasforge.workflow.core.form;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.core.WorkflowFlowMode;

import java.util.List;
import java.util.Map;

public final class WorkflowFormException extends ApplicationException {

    private WorkflowFormException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    private WorkflowFormException(
            ErrorType errorType,
            String errorCode,
            String message,
            Map<String, Object> details
    ) {
        super(errorType, errorCode, message, details);
    }

    public static WorkflowFormException notFound() {
        return new WorkflowFormException(
                ErrorType.NOT_FOUND,
                "WORKFLOW_FORM_NOT_FOUND",
                "Workflow form was not found"
        );
    }

    public static WorkflowFormException notConfigured(Long nodeId) {
        return new WorkflowFormException(
                ErrorType.BUSINESS,
                "WORKFLOW_FORM_NOT_CONFIGURED",
                "Workflow node " + nodeId + " has no form configured"
        );
    }

    public static WorkflowFormException handlerNotFound(String formCode) {
        return new WorkflowFormException(
                ErrorType.INTERNAL,
                "WORKFLOW_FORM_HANDLER_NOT_FOUND",
                "Workflow form handler was not found for " + formCode
        );
    }

    public static WorkflowFormException schemaOutdated(int expected) {
        return new WorkflowFormException(
                ErrorType.CONFLICT,
                "WORKFLOW_FORM_SCHEMA_OUTDATED",
                "Workflow form schema is outdated; expected version " + expected
        );
    }

    public static WorkflowFormException revisionConflict(String expected) {
        return new WorkflowFormException(
                ErrorType.CONFLICT,
                "WORKFLOW_FORM_REVISION_CONFLICT",
                "Workflow form revision conflict; expected " + expected
        );
    }

    public static WorkflowFormException validationFailed(List<WorkflowFormFieldError> errors) {
        List<Map<String, Object>> fieldErrors = List.copyOf(errors).stream()
                .map(error -> Map.<String, Object>of(
                        "field", error.field(),
                        "code", error.code(),
                        "message", error.message()
                ))
                .toList();
        String message = errors.isEmpty()
                ? "Workflow form validation failed"
                : "Workflow form validation failed: " + errors.getFirst().field() + " " + errors.getFirst().message();
        return new WorkflowFormException(
                ErrorType.BUSINESS,
                "WORKFLOW_FORM_VALIDATION_FAILED",
                message,
                Map.of("fieldErrors", fieldErrors)
        );
    }

    public static WorkflowFormException nodeNotOperable(String nodeKey) {
        return new WorkflowFormException(
                ErrorType.BUSINESS,
                "WORKFLOW_NODE_NOT_OPERABLE",
                "Workflow node is not operable: " + nodeKey
        );
    }

    public static WorkflowFormException modeNotSupported(WorkflowFlowMode flowMode) {
        return new WorkflowFormException(
                ErrorType.CONFLICT,
                "WORKFLOW_MODE_NOT_SUPPORTED",
                "Workflow form API does not support flow mode: " + flowMode
        );
    }

    public static WorkflowFormException duplicateSubmission(String nodeKey) {
        return new WorkflowFormException(
                ErrorType.CONFLICT,
                "WORKFLOW_FORM_DUPLICATE_SUBMISSION",
                "Workflow form was already submitted for node " + nodeKey
        );
    }
}
