package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.graph.WorkflowNodeType;

import java.util.Map;
import java.util.Objects;

public record WorkflowNodeExecutionContext(
        Long tenantId,
        Long workflowInstanceId,
        Long nodeRunId,
        String nodeKey,
        WorkflowNodeType nodeType,
        Map<String, Object> inputRefs,
        Map<String, Object> nodeConfig,
        Map<String, Object> nodeExtension,
        int attemptNo,
        java.time.Instant activatedAt,
        Long attemptId,
        Long fencingToken,
        java.time.Instant attemptDeadline
) {

    public WorkflowNodeExecutionContext(Long tenantId, Long workflowInstanceId, Long nodeRunId, String nodeKey,
            WorkflowNodeType nodeType, Map<String, Object> inputRefs, Map<String, Object> nodeConfig,
            Map<String, Object> nodeExtension, int attemptNo, java.time.Instant activatedAt) {
        this(tenantId, workflowInstanceId, nodeRunId, nodeKey, nodeType, inputRefs, nodeConfig, nodeExtension,
                attemptNo, activatedAt, null, null, null);
    }

    public WorkflowNodeExecutionContext {
        if (attemptId == null ? fencingToken != null || attemptDeadline != null
                : attemptId <= 0 || fencingToken == null || fencingToken <= 0 || attemptDeadline == null) {
            throw new IllegalArgumentException("invalid workflow attempt provenance");
        }
        Objects.requireNonNull(activatedAt, "activatedAt must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        nodeKey = WorkflowRuntimeContracts.requireText(nodeKey, "nodeKey");
        Objects.requireNonNull(nodeType, "nodeType must not be null");
        inputRefs = WorkflowRuntimeContracts.copyMap(inputRefs, "inputRefs");
        nodeConfig = WorkflowRuntimeContracts.copyMap(nodeConfig, "nodeConfig");
        nodeExtension = WorkflowRuntimeContracts.copyMap(nodeExtension, "nodeExtension");
        attemptNo = WorkflowRuntimeContracts.requirePositive(attemptNo, "attemptNo");
    }
}
