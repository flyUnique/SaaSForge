package io.saasforge.workflow.core.signal;

import java.time.Instant;
import java.util.Objects;

public record WorkflowSignalSubscription(
        Long id,
        Long sourceAppId,
        Long tenantId,
        Long workflowInstanceId,
        Long nodeRunId,
        String signalType,
        String correlationKey,
        String successPort,
        String status,
        String consumedMessageId,
        Instant createdAt,
        Instant consumedAt,
        Instant updatedAt,
        int versionNo,
        boolean owned
) {

    public WorkflowSignalSubscription(Long id, Long sourceAppId, Long tenantId, Long workflowInstanceId, Long nodeRunId,
            String signalType, String correlationKey, String successPort, String status, String consumedMessageId,
            Instant createdAt, Instant consumedAt, Instant updatedAt, int versionNo) {
        this(id, sourceAppId, tenantId, workflowInstanceId, nodeRunId, signalType, correlationKey, successPort, status,
                consumedMessageId, createdAt, consumedAt, updatedAt, versionNo, false);
    }

    public WorkflowSignalSubscription {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        signalType = requireText(signalType, "signalType");
        correlationKey = requireText(correlationKey, "correlationKey");
        successPort = requireText(successPort, "successPort");
        status = requireText(status, "status");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must be non-negative");
        }
    }

    public boolean consumed() {
        return "CONSUMED".equals(status);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
