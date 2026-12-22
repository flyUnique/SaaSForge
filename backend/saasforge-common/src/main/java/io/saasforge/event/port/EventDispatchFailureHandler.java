package io.saasforge.event.port;

import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;

public interface EventDispatchFailureHandler {

    void handle(String listenerName, EventDispatchMode dispatchMode, EventEnvelope envelope, Exception exception);

    static EventDispatchFailureHandler noop() {
        return (listenerName, dispatchMode, envelope, exception) -> {
        };
    }
}
