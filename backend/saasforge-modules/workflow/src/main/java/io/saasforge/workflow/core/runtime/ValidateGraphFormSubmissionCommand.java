package io.saasforge.workflow.core.runtime;

import java.util.List;
import java.util.Objects;

public record ValidateGraphFormSubmissionCommand(
        Long tenantId,
        Long workflowInstanceId,
        Long nodeRunId,
        List<String> selectedPorts
) {

    public ValidateGraphFormSubmissionCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        selectedPorts = WorkflowRuntimeContracts.copyList(selectedPorts, "selectedPorts");
        selectedPorts.forEach(port -> WorkflowRuntimeContracts.requireText(port, "selectedPort"));
    }
}
