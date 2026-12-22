package io.saasforge.messaging.core;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerMessageMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerMessageMetrics metrics = new MicrometerMessageMetrics(registry);

    @Test
    void recordsOutboxPublishOutcome() {
        metrics.recordOutboxPublished("domain-event", MessageBrokerType.RABBITMQ, "success");

        assertThat(registry.get("saasforge.messaging.outbox.published")
                .tag("channel_code", "domain-event")
                .tag("broker", "RABBITMQ")
                .tag("outcome", "success")
                .counter()
                .count()).isEqualTo(1.0);
    }

    @Test
    void recordsConsumerDuration() {
        metrics.recordConsumer("domain-event", MessageBrokerType.RABBITMQ, "failure", Duration.ofMillis(12));

        assertThat(registry.get("saasforge.messaging.consumer.duration")
                .tag("channel_code", "domain-event")
                .tag("broker", "RABBITMQ")
                .tag("outcome", "failure")
                .timer()
                .count()).isEqualTo(1);
    }
}
