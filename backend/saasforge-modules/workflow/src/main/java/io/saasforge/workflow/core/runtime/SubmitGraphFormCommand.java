package io.saasforge.workflow.core.runtime;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record SubmitGraphFormCommand(
        Long tenantId,
        Long workflowInstanceId,
        Long nodeRunId,
        Map<String, Object> outputRefs,
        List<String> selectedPorts
) {

    public SubmitGraphFormCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        outputRefs = WorkflowRuntimeContracts.copyMap(outputRefs, "outputRefs");
        selectedPorts = WorkflowRuntimeContracts.copyList(selectedPorts, "selectedPorts");
        selectedPorts.forEach(port -> WorkflowRuntimeContracts.requireText(port, "selectedPort"));
    }
}
