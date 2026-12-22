package io.saasforge.event.metrics;

import io.saasforge.event.model.EventDispatchMode;

import java.time.Duration;

public interface EventMetrics {

    void recordPublished(String eventType, EventDispatchMode dispatchMode);

    void recordListener(
            String eventType,
            String listenerName,
            EventDispatchMode dispatchMode,
            String outcome,
            Duration duration
    );

    static EventMetrics noop() {
        return new EventMetrics() {
            @Override
            public void recordPublished(String eventType, EventDispatchMode dispatchMode) {
            }

            @Override
            public void recordListener(
                    String eventType,
                    String listenerName,
                    EventDispatchMode dispatchMode,
                    String outcome,
                    Duration duration
            ) {
            }
        };
    }
}
