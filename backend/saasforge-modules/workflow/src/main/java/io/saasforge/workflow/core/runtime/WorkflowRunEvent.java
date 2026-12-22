package io.saasforge.workflow.core.runtime;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record WorkflowRunEvent(
        Long tenantId,
        Long workflowInstanceId,
        long sequence,
        String eventType,
        Map<String, Object> payload,
        Instant occurredAt
) {

    public WorkflowRunEvent {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be positive");
        }
        eventType = WorkflowRuntimeContracts.requireText(eventType, "eventType");
        payload = WorkflowRuntimeContracts.copyMap(payload, "payload");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    }
}
