package io.saasforge.event.action;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ActionTriggerEnvelope(
        String triggerId,
        String actionCode,
        ActionOutcome outcome,
        int schemaVersion,
        String bizType,
        String bizId,
        Instant occurredAt,
        Map<String, Object> payload,
        Map<String, String> context
) {

    public ActionTriggerEnvelope {
        requireText(triggerId, "triggerId must not be blank");
        if (actionCode == null || !actionCode.matches("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+")) {
            throw new IllegalArgumentException("invalid actionCode: " + actionCode);
        }
        if (outcome == null) {
            throw new IllegalArgumentException("outcome must not be null");
        }
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be positive");
        }
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        if (occurredAt == null) {
            throw new IllegalArgumentException("occurredAt must not be null");
        }
        payload = Map.copyOf(Objects.requireNonNull(payload, "payload must not be null"));
        context = Map.copyOf(Objects.requireNonNull(context, "context must not be null"));
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
