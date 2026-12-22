package io.saasforge.workflow.core.runtime;

import java.util.Objects;

public record AcceptWorkflowAttemptResultCommand(
        Long tenantId,
        Long workflowInstanceId,
        Long attemptId,
        WorkflowNodeExecutionResult result
) {

    public AcceptWorkflowAttemptResultCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        Objects.requireNonNull(result, "result must not be null");
    }
}
