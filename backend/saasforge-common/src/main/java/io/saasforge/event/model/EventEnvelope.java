package io.saasforge.event.model;

import java.time.Instant;
import java.util.Map;

public record EventEnvelope(
        String eventId,
        String eventType,
        int schemaVersion,
        String aggregateType,
        String aggregateId,
        Instant occurredAt,
        Map<String, Object> payload,
        Map<String, String> context
) {

    public EventEnvelope {
        payload = Map.copyOf(payload);
        context = Map.copyOf(context);
    }
}
