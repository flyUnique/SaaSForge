package io.saasforge.app.workflow.application;

import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ReceiveWorkflowSignalCommand(
        SecurityContext context,
        Long runId,
        String signalType,
        String correlationKey,
        String messageId,
        Map<String, Object> payload,
        Instant occurredAt
) {

    public ReceiveWorkflowSignalCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(runId, "runId must not be null");
        signalType = requireText(signalType, "signalType");
        correlationKey = requireText(correlationKey, "correlationKey");
        messageId = requireText(messageId, "messageId");
        payload = Map.copyOf(Objects.requireNonNullElse(payload, Map.of()));
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
