package io.saasforge.workflow.core.runtime;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record WorkflowNodeAttempt(
        Long id,
        Long tenantId,
        Long workflowInstanceId,
        Long nodeRunId,
        int attemptNo,
        WorkflowNodeAttemptStatus status,
        String executorType,
        String executorRef,
        String inputDigest,
        String idempotencyKey,
        String deliveryKey,
        Long asyncJobId,
        Long fencingToken,
        Instant leaseUntil,
        Instant startedAt,
        Instant completedAt,
        Map<String, Object> receipt,
        Map<String, Object> result,
        Map<String, Object> usage,
        Map<String, Object> error,
        Instant createdAt,
        Instant updatedAt,
        int versionNo
) {

    public Instant recoveryAt() {
        return Objects.requireNonNull(leaseUntil, "execution attempt has no lease");
    }

    public WorkflowNodeAttempt {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        attemptNo = WorkflowRuntimeContracts.requirePositive(attemptNo, "attemptNo");
        Objects.requireNonNull(status, "status must not be null");
        if (status == WorkflowNodeAttemptStatus.RUNNING && (leaseUntil == null || startedAt == null
                || fencingToken == null || fencingToken <= 0)) {
            throw new IllegalArgumentException("running attempt requires a start time, explicit lease and positive fence");
        }
        executorType = WorkflowRuntimeContracts.requireText(executorType, "executorType");
        inputDigest = WorkflowRuntimeContracts.requireText(inputDigest, "inputDigest");
        idempotencyKey = WorkflowRuntimeContracts.requireText(idempotencyKey, "idempotencyKey");
        receipt = WorkflowRuntimeContracts.copyMap(receipt, "receipt");
        result = WorkflowRuntimeContracts.copyMap(result, "result");
        usage = WorkflowRuntimeContracts.copyMap(usage, "usage");
        error = WorkflowRuntimeContracts.copyMap(error, "error");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        versionNo = WorkflowRuntimeContracts.requireNonNegative(versionNo, "versionNo");
    }
}
