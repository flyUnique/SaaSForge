package io.saasforge.workflow.core.runtime;

import java.util.Objects;

public record ExecuteReadyGraphNodesCommand(
        Long tenantId,
        Long workflowInstanceId,
        int maxExecutions
) {

    public ExecuteReadyGraphNodesCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        maxExecutions = WorkflowRuntimeContracts.requirePositive(maxExecutions, "maxExecutions");
    }
}
