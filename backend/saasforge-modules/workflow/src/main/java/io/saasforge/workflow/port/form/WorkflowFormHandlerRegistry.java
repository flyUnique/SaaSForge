package io.saasforge.workflow.port.form;

import io.saasforge.workflow.core.form.WorkflowFormException;

import java.util.Optional;

public interface WorkflowFormHandlerRegistry {

    default Optional<WorkflowFormHandler> find(String formCode) {
        try {
            return Optional.of(require(formCode));
        } catch (WorkflowFormException exception) {
            if ("WORKFLOW_FORM_HANDLER_NOT_FOUND".equals(exception.errorCode())) {
                return Optional.empty();
            }
            throw exception;
        }
    }

    WorkflowFormHandler require(String formCode);
}
