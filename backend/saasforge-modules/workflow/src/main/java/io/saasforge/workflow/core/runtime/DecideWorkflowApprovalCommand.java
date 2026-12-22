package io.saasforge.workflow.core.runtime;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record DecideWorkflowApprovalCommand(
        Long tenantId,
        Long workflowInstanceId,
        Long nodeRunId,
        Map<String, Object> outputRefs,
        List<String> selectedPorts,
        List<String> deciderCandidateKeys
) {

    public DecideWorkflowApprovalCommand(
            Long tenantId,
            Long workflowInstanceId,
            Long nodeRunId,
            Map<String, Object> outputRefs,
            List<String> selectedPorts
    ) {
        this(tenantId, workflowInstanceId, nodeRunId, outputRefs, selectedPorts, List.of());
    }

    public DecideWorkflowApprovalCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        outputRefs = WorkflowRuntimeContracts.copyMap(outputRefs, "outputRefs");
        selectedPorts = WorkflowRuntimeContracts.copyList(selectedPorts, "selectedPorts");
        deciderCandidateKeys = WorkflowRuntimeContracts.copyList(deciderCandidateKeys, "deciderCandidateKeys");
        if (selectedPorts.isEmpty()) {
            throw new IllegalArgumentException("selectedPorts must not be empty");
        }
        selectedPorts.forEach(port -> WorkflowRuntimeContracts.requireText(port, "selectedPort"));
        deciderCandidateKeys.forEach(candidate -> WorkflowRuntimeContracts.requireText(candidate, "deciderCandidateKey"));
    }
}
