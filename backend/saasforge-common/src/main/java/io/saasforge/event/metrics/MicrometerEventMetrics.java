package io.saasforge.event.metrics;

import io.saasforge.event.model.EventDispatchMode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Objects;

public final class MicrometerEventMetrics implements EventMetrics {

    private final MeterRegistry meterRegistry;

    public MicrometerEventMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
    }

    @Override
    public void recordPublished(String eventType, EventDispatchMode dispatchMode) {
        Counter.builder("saasforge.event.published")
                .tag("event_type", eventType)
                .tag("dispatch_mode", dispatchMode.name())
                .register(meterRegistry)
                .increment();
    }

    @Override
    public void recordListener(
            String eventType,
            String listenerName,
            EventDispatchMode dispatchMode,
            String outcome,
            Duration duration
    ) {
        Timer.builder("saasforge.event.listener.duration")
                .tag("event_type", eventType)
                .tag("listener_name", listenerName)
                .tag("dispatch_mode", dispatchMode.name())
                .tag("outcome", outcome)
                .register(meterRegistry)
                .record(duration);
    }
}
