package io.saasforge.workflow.core.runtime;

import java.util.Objects;

public record RescheduleDueGraphRetriesCommand(
        Long tenantId,
        Long workflowInstanceId,
        int maxNodeRuns
) {

    public RescheduleDueGraphRetriesCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        maxNodeRuns = WorkflowRuntimeContracts.requirePositive(maxNodeRuns, "maxNodeRuns");
    }
}
