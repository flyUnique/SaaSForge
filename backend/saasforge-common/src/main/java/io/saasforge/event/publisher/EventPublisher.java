package io.saasforge.event.publisher;

import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventEnvelope;

public interface EventPublisher {

    EventEnvelope publish(DomainEvent event, EventContext context);

    /**
     * Publishes required asynchronous delivery intents inside the caller transaction.
     * Implementations must propagate enqueue failures; external acknowledgement is separate.
     */
    default EventEnvelope publishRequired(DomainEvent event, EventContext context) {
        throw new UnsupportedOperationException("required event publication is unavailable");
    }

    /**
     * Publishes an event from an already committed transaction callback.
     * Implementations must not register another after-commit callback for
     * {@code SYNC_AFTER_COMMIT} listeners.
     */
    default EventEnvelope publishAfterCommit(DomainEvent event, EventContext context) {
        return publish(event, context);
    }
}
