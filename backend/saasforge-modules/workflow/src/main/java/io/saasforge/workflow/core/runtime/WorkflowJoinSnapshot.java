package io.saasforge.workflow.core.runtime;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record WorkflowJoinSnapshot(
        Long id,
        Long tenantId,
        Long workflowInstanceId,
        String joinNodeKey,
        String joinActivationKey,
        String joinMode,
        int requiredArrivals,
        List<String> expectedEdgeKeys,
        Instant frozenAt
) {

    public WorkflowJoinSnapshot {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        joinNodeKey = WorkflowRuntimeContracts.requireText(joinNodeKey, "joinNodeKey");
        joinActivationKey = WorkflowRuntimeContracts.requireText(joinActivationKey, "joinActivationKey");
        joinMode = WorkflowRuntimeContracts.requireText(joinMode, "joinMode");
        requiredArrivals = WorkflowRuntimeContracts.requirePositive(requiredArrivals, "requiredArrivals");
        expectedEdgeKeys = WorkflowRuntimeContracts.copyList(expectedEdgeKeys, "expectedEdgeKeys");
        expectedEdgeKeys.forEach(edgeKey -> WorkflowRuntimeContracts.requireText(edgeKey, "expectedEdgeKey"));
        Objects.requireNonNull(frozenAt, "frozenAt must not be null");
    }
}
