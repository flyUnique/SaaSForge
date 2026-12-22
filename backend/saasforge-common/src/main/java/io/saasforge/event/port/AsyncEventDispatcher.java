package io.saasforge.event.port;

import io.saasforge.event.model.EventEnvelope;

public interface AsyncEventDispatcher {

    void dispatch(String listenerName, EventEnvelope envelope);
}
