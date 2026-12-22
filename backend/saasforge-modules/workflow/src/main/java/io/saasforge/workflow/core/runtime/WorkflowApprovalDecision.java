package io.saasforge.workflow.core.runtime;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowApprovalDecision(
        Long id,
        Long tenantId,
        Long workflowInstanceId,
        Long approvalTaskId,
        Long nodeRunId,
        Long attemptId,
        String deciderType,
        String deciderId,
        String decision,
        Map<String, Object> outputRefs,
        List<String> selectedPorts,
        Instant decidedAt,
        Instant createdAt
) {

    public WorkflowApprovalDecision {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(approvalTaskId, "approvalTaskId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        deciderType = WorkflowRuntimeContracts.requireText(deciderType, "deciderType");
        deciderId = WorkflowRuntimeContracts.requireText(deciderId, "deciderId");
        decision = WorkflowRuntimeContracts.requireText(decision, "decision");
        outputRefs = WorkflowRuntimeContracts.copyMap(outputRefs, "outputRefs");
        selectedPorts = WorkflowRuntimeContracts.copyList(selectedPorts, "selectedPorts");
        selectedPorts.forEach(port -> WorkflowRuntimeContracts.requireText(port, "selectedPort"));
        Objects.requireNonNull(decidedAt, "decidedAt must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    public String deciderKey() {
        return deciderType + ":" + deciderId;
    }
}
