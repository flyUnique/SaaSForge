package io.saasforge.workflow.core.runtime;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowApprovalTask(
        Long id,
        Long tenantId,
        Long workflowInstanceId,
        Long nodeRunId,
        Long attemptId,
        WorkflowApprovalTaskStatus status,
        WorkflowApprovalPolicy.Mode policyMode,
        int requiredApprovals,
        List<String> candidateKeys,
        Map<String, Object> policy,
        Map<String, Object> assigneePolicy,
        Map<String, Object> decisionSchema,
        Instant deadlineAt,
        Instant createdAt,
        Instant completedAt,
        Instant updatedAt,
        int versionNo
) {

    public WorkflowApprovalTask {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(policyMode, "policyMode must not be null");
        requiredApprovals = WorkflowRuntimeContracts.requirePositive(requiredApprovals, "requiredApprovals");
        candidateKeys = WorkflowRuntimeContracts.copyList(candidateKeys, "candidateKeys");
        candidateKeys.forEach(candidate -> WorkflowRuntimeContracts.requireText(candidate, "candidateKey"));
        policy = WorkflowRuntimeContracts.copyMap(policy, "policy");
        assigneePolicy = WorkflowRuntimeContracts.copyMap(assigneePolicy, "assigneePolicy");
        decisionSchema = WorkflowRuntimeContracts.copyMap(decisionSchema, "decisionSchema");
        Objects.requireNonNull(deadlineAt, "deadlineAt must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        versionNo = WorkflowRuntimeContracts.requireNonNegative(versionNo, "versionNo");
    }

    public WorkflowApprovalTask complete(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (status == WorkflowApprovalTaskStatus.COMPLETED) {
            return this;
        }
        return new WorkflowApprovalTask(
                id,
                tenantId,
                workflowInstanceId,
                nodeRunId,
                attemptId,
                WorkflowApprovalTaskStatus.COMPLETED,
                policyMode,
                requiredApprovals,
                candidateKeys,
                policy,
                assigneePolicy,
                decisionSchema,
                deadlineAt,
                createdAt,
                now,
                now,
                versionNo + 1
        );
    }

    public WorkflowApprovalTask timedOut(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (status == WorkflowApprovalTaskStatus.TIMED_OUT) {
            return this;
        }
        return new WorkflowApprovalTask(
                id,
                tenantId,
                workflowInstanceId,
                nodeRunId,
                attemptId,
                WorkflowApprovalTaskStatus.TIMED_OUT,
                policyMode,
                requiredApprovals,
                candidateKeys,
                policy,
                assigneePolicy,
                decisionSchema,
                deadlineAt,
                createdAt,
                now,
                now,
                versionNo + 1
        );
    }
}
