package io.saasforge.workflow.core.runtime;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record WorkflowToken(
        Long id,
        Long tenantId,
        Long workflowInstanceId,
        String tokenKey,
        Long sourceNodeRunId,
        String sourceNodeKey,
        String sourcePort,
        String targetNodeKey,
        String branchGroupKey,
        Integer joinEpoch,
        int iterationNo,
        String iterationPath,
        String status,
        Map<String, Object> payloadRefs,
        Instant createdAt,
        Instant consumedAt
) {

    public WorkflowToken {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        tokenKey = WorkflowRuntimeContracts.requireText(tokenKey, "tokenKey");
        iterationNo = WorkflowRuntimeContracts.requireNonNegative(iterationNo, "iterationNo");
        iterationPath = WorkflowRuntimeContracts.requireText(iterationPath, "iterationPath");
        status = WorkflowRuntimeContracts.requireText(status, "status");
        payloadRefs = WorkflowRuntimeContracts.copyMap(payloadRefs, "payloadRefs");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
