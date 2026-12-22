package io.saasforge.messaging.core;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Objects;

public final class MicrometerMessageMetrics implements MessageMetrics {

    private final MeterRegistry meterRegistry;

    public MicrometerMessageMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
    }

    @Override
    public void recordOutboxPublished(String channelCode, MessageBrokerType broker, String outcome) {
        Counter.builder("saasforge.messaging.outbox.published")
                .tag("channel_code", channelCode)
                .tag("broker", broker.name())
                .tag("outcome", outcome)
                .register(meterRegistry)
                .increment();
    }

    @Override
    public void recordConsumer(String channelCode, MessageBrokerType broker, String outcome, Duration duration) {
        Timer.builder("saasforge.messaging.consumer.duration")
                .tag("channel_code", channelCode)
                .tag("broker", broker.name())
                .tag("outcome", outcome)
                .register(meterRegistry)
                .record(duration);
    }
}
