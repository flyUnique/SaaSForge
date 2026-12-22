package io.saasforge.workflow.core.runtime;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record WorkflowBranchSnapshot(
        Long id,
        Long tenantId,
        Long workflowInstanceId,
        String branchActivationKey,
        Long sourceNodeRunId,
        String sourceNodeKey,
        List<String> selectedEdgeKeys,
        List<String> selectedTargetNodeKeys,
        Instant createdAt
) {

    public WorkflowBranchSnapshot {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        branchActivationKey = WorkflowRuntimeContracts.requireText(branchActivationKey, "branchActivationKey");
        Objects.requireNonNull(sourceNodeRunId, "sourceNodeRunId must not be null");
        sourceNodeKey = WorkflowRuntimeContracts.requireText(sourceNodeKey, "sourceNodeKey");
        selectedEdgeKeys = WorkflowRuntimeContracts.copyList(selectedEdgeKeys, "selectedEdgeKeys");
        selectedEdgeKeys.forEach(edgeKey -> WorkflowRuntimeContracts.requireText(edgeKey, "selectedEdgeKey"));
        selectedTargetNodeKeys = WorkflowRuntimeContracts.copyList(selectedTargetNodeKeys, "selectedTargetNodeKeys");
        selectedTargetNodeKeys.forEach(nodeKey -> WorkflowRuntimeContracts.requireText(nodeKey, "selectedTargetNodeKey"));
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
