package io.saasforge.event.listener;

import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;

public interface DomainEventListener {

    String WILDCARD_EVENT_TYPE = "*";

    String listenerName();

    String eventType();

    EventDispatchMode dispatchMode();

    void onEvent(EventEnvelope envelope);

    default boolean supports(String candidateEventType) {
        return WILDCARD_EVENT_TYPE.equals(eventType()) || eventType().equals(candidateEventType);
    }
}
