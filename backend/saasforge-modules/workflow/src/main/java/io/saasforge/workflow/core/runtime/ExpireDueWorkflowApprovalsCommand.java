package io.saasforge.workflow.core.runtime;

import java.util.Objects;

public record ExpireDueWorkflowApprovalsCommand(
        Long tenantId,
        Long workflowInstanceId,
        int maxTasks
) {

    public ExpireDueWorkflowApprovalsCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        if (maxTasks < 1) {
            throw new IllegalArgumentException("maxTasks must be positive");
        }
    }
}
