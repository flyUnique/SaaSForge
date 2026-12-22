package io.saasforge.event.port;

import io.saasforge.event.model.EventEnvelope;

public interface OutboxEventPublisher {

    void enqueue(String listenerName, EventEnvelope envelope);

    /** Enqueues a required durable intent in the caller transaction; unsupported adapters fail closed. */
    default void enqueueRequired(String listenerName, EventEnvelope envelope) {
        throw new UnsupportedOperationException("required outbox enqueue is unavailable");
    }

    default void enqueueAfterCommit(String listenerName, EventEnvelope envelope) {
        enqueue(listenerName, envelope);
    }
}
