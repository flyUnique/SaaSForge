package io.saasforge.event.model;

import java.util.Map;

public interface DomainEvent {

    String eventType();

    default int schemaVersion() {
        return 1;
    }

    String aggregateType();

    String aggregateId();

    Map<String, Object> payload();
}
