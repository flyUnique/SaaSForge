package io.saasforge.workflow.core.runtime;

import java.util.Objects;

public record GetGraphFormCommand(
        Long tenantId,
        Long workflowInstanceId,
        Long nodeRunId
) {

    public GetGraphFormCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
    }
}
