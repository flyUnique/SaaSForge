package io.saasforge.reporting.application.port;

import io.saasforge.event.model.DomainEvent;

import java.util.Map;
import java.util.Objects;

public record ReportingNotificationEvent(
        String eventType,
        String aggregateType,
        String aggregateId,
        Map<String, Object> payload
) implements DomainEvent {

    public ReportingNotificationEvent {
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        payload = Map.copyOf(Objects.requireNonNull(payload, "payload"));
    }
}
