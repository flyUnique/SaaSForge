package io.saasforge.workflow.core.signal;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record WorkflowSignalMessage(
        Long sourceAppId,
        Long tenantId,
        String signalType,
        String correlationKey,
        String messageId,
        Map<String, Object> payload,
        Instant occurredAt
) {

    public WorkflowSignalMessage {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        signalType = requireText(signalType, "signalType");
        correlationKey = requireText(correlationKey, "correlationKey");
        messageId = requireText(messageId, "messageId");
        payload = io.saasforge.common.json.JsonValues.immutableJsonMap(payload, "payload");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
