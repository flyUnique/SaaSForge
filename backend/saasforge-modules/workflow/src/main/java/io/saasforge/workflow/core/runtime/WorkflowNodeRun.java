package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.graph.WorkflowNodeType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowNodeRun(
        Long id,
        Long tenantId,
        Long workflowInstanceId,
        String nodeKey,
        WorkflowNodeType nodeType,
        String activationKey,
        int iterationNo,
        String iterationPath,
        String branchGroupKey,
        Integer joinEpoch,
        WorkflowNodeRunStatus status,
        Map<String, Object> inputRefs,
        Map<String, Object> outputRefs,
        List<String> selectedPorts,
        Map<String, Object> error,
        Map<String, Object> draftPayload,
        String draftClientRevision,
        String draftSavedByType,
        String draftSavedById,
        Instant draftSavedAt,
        Instant deadlineAt,
        Instant readyAt,
        Instant startedAt,
        Instant completedAt,
        Instant createdAt,
        Instant updatedAt,
        int versionNo
) {

    public WorkflowNodeRun {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        nodeKey = WorkflowRuntimeContracts.requireText(nodeKey, "nodeKey");
        Objects.requireNonNull(nodeType, "nodeType must not be null");
        activationKey = WorkflowRuntimeContracts.requireText(activationKey, "activationKey");
        iterationNo = WorkflowRuntimeContracts.requireNonNegative(iterationNo, "iterationNo");
        iterationPath = WorkflowRuntimeContracts.requireText(iterationPath, "iterationPath");
        Objects.requireNonNull(status, "status must not be null");
        inputRefs = WorkflowRuntimeContracts.copyMap(inputRefs, "inputRefs");
        outputRefs = WorkflowRuntimeContracts.copyMap(outputRefs, "outputRefs");
        selectedPorts = WorkflowRuntimeContracts.copyList(selectedPorts, "selectedPorts");
        selectedPorts.forEach(port -> WorkflowRuntimeContracts.requireText(port, "selectedPort"));
        error = WorkflowRuntimeContracts.copyMap(error, "error");
        draftPayload = WorkflowRuntimeContracts.copyMap(draftPayload, "draftPayload");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        versionNo = WorkflowRuntimeContracts.requireNonNegative(versionNo, "versionNo");
    }
}
