package io.saasforge.workflow.core.runtime;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.core.WorkflowFlowMode;

import java.util.Map;

public final class WorkflowRuntimeException extends ApplicationException {

    private WorkflowRuntimeException(ErrorType errorType, String errorCode, String message,
            boolean enableSuppression, boolean writableStackTrace) {
        super(errorType, errorCode, message, Map.of(), null, enableSuppression, writableStackTrace);
    }

    public static WorkflowRuntimeException templateNotFound() {
        return new WorkflowRuntimeException(ErrorType.NOT_FOUND, "WORKFLOW_TEMPLATE_NOT_FOUND",
                "Workflow template was not found", false, false);
    }

    public static WorkflowRuntimeException templateBindingInvalid() {
        return new WorkflowRuntimeException(ErrorType.CONFLICT, "WORKFLOW_TEMPLATE_BINDING_INVALID",
                "Workflow template binding is invalid", false, false);
    }

    public static WorkflowRuntimeException nativeConditionRuntimeUnavailable() {
        return new WorkflowRuntimeException(ErrorType.CONFLICT, "WORKFLOW_NATIVE_CONDITION_UNAVAILABLE",
                "Native workflow condition execution is not configured", false, false);
    }

    public static WorkflowRuntimeException executorUnavailable() {
        return new WorkflowRuntimeException(ErrorType.CONFLICT, "WORKFLOW_EXECUTOR_UNAVAILABLE",
                "A ready workflow node has no configured executor", false, false);
    }

    public static WorkflowRuntimeException templateReleaseInvalid() {
        return new WorkflowRuntimeException(ErrorType.CONFLICT, "WORKFLOW_TEMPLATE_RELEASE_INVALID",
                "Workflow template release is invalid", false, false);
    }

    private WorkflowRuntimeException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public static WorkflowRuntimeException publishedTemplateNotFound(String flowCode) {
        return new WorkflowRuntimeException(
                ErrorType.NOT_FOUND,
                "WORKFLOW_TEMPLATE_NOT_FOUND",
                "Published workflow template was not found for " + flowCode
        );
    }

    public static WorkflowRuntimeException modeNotSupported(WorkflowFlowMode flowMode) {
        return new WorkflowRuntimeException(
                ErrorType.CONFLICT,
                "WORKFLOW_MODE_NOT_SUPPORTED",
                "Graph workflow runtime does not support flow mode: " + flowMode
        );
    }
}
