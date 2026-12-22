package io.saasforge.workflow.port;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public interface WorkflowTemplateCompilationGuard {
    void requireNoActiveTransaction();

    static WorkflowTemplateCompilationGuard unavailable() {
        return () -> { throw new ApplicationException(ErrorType.INTERNAL, "WORKFLOW_TEMPLATE_COMPILATION_UNAVAILABLE",
                "Workflow template compilation capability is unavailable"); };
    }
}
