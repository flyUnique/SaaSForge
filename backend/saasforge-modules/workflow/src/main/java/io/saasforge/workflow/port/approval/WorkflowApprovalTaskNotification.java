package io.saasforge.workflow.port.approval;

import io.saasforge.workflow.core.runtime.WorkflowApprovalTaskStatus;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowApprovalTaskNotification(
        Long sourceAppId,
        Long tenantId,
        Long workflowInstanceId,
        String flowCode,
        int flowVersion,
        Long nodeRunId,
        String nodeKey,
        String nodeName,
        Long approvalTaskId,
        WorkflowApprovalTaskStatus status,
        List<String> candidateKeys,
        Map<String, Object> assigneePolicy,
        Instant deadlineAt
) {

    public WorkflowApprovalTaskNotification {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        flowCode = requireText(flowCode, "flowCode");
        if (flowVersion <= 0) {
            throw new IllegalArgumentException("flowVersion must be positive");
        }
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        nodeKey = requireText(nodeKey, "nodeKey");
        nodeName = requireText(nodeName, "nodeName");
        Objects.requireNonNull(approvalTaskId, "approvalTaskId must not be null");
        Objects.requireNonNull(status, "status must not be null");
        LinkedHashSet<String> normalizedCandidates = new LinkedHashSet<>();
        Objects.requireNonNull(candidateKeys, "candidateKeys must not be null")
                .forEach(candidate -> normalizedCandidates.add(requireText(candidate, "candidateKey")));
        candidateKeys = List.copyOf(normalizedCandidates);
        assigneePolicy = Map.copyOf(Objects.requireNonNull(assigneePolicy, "assigneePolicy must not be null"));
        Objects.requireNonNull(deadlineAt, "deadlineAt must not be null");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }
}
