package io.saasforge.messaging.adapter.event;

import io.saasforge.event.model.EventEnvelope;

public record EventMessagingPayload(String listenerName, EventEnvelope envelope) {
}
