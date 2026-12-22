package io.saasforge.workflow.core.runtime;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record WorkflowJoinArrival(
        Long id,
        Long tenantId,
        Long workflowInstanceId,
        String joinNodeKey,
        String joinActivationKey,
        String edgeKey,
        Long sourceNodeRunId,
        String sourceNodeKey,
        String sourcePort,
        String tokenKey,
        Map<String, Object> payloadRefs,
        Instant arrivedAt
) {

    public WorkflowJoinArrival {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        joinNodeKey = WorkflowRuntimeContracts.requireText(joinNodeKey, "joinNodeKey");
        joinActivationKey = WorkflowRuntimeContracts.requireText(joinActivationKey, "joinActivationKey");
        edgeKey = WorkflowRuntimeContracts.requireText(edgeKey, "edgeKey");
        Objects.requireNonNull(sourceNodeRunId, "sourceNodeRunId must not be null");
        sourceNodeKey = WorkflowRuntimeContracts.requireText(sourceNodeKey, "sourceNodeKey");
        sourcePort = WorkflowRuntimeContracts.requireText(sourcePort, "sourcePort");
        tokenKey = WorkflowRuntimeContracts.requireText(tokenKey, "tokenKey");
        payloadRefs = WorkflowRuntimeContracts.copyMap(payloadRefs, "payloadRefs");
        Objects.requireNonNull(arrivedAt, "arrivedAt must not be null");
    }
}
