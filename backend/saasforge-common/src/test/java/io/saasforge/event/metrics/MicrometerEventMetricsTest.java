package io.saasforge.event.metrics;

import io.saasforge.event.model.EventDispatchMode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerEventMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerEventMetrics metrics = new MicrometerEventMetrics(registry);

    @Test
    void recordsPublishedEventWithLowCardinalityTags() {
        metrics.recordPublished("OrderPaid", EventDispatchMode.SYNC_AFTER_COMMIT);

        assertThat(registry.get("saasforge.event.published")
                .tag("event_type", "OrderPaid")
                .tag("dispatch_mode", "SYNC_AFTER_COMMIT")
                .counter()
                .count()).isEqualTo(1.0);
    }

    @Test
    void recordsListenerDurationWithOutcome() {
        metrics.recordListener(
                "OrderPaid",
                "notify-customer",
                EventDispatchMode.SYNC_AFTER_COMMIT,
                "success",
                Duration.ofMillis(25)
        );

        assertThat(registry.get("saasforge.event.listener.duration")
                .tag("event_type", "OrderPaid")
                .tag("listener_name", "notify-customer")
                .tag("dispatch_mode", "SYNC_AFTER_COMMIT")
                .tag("outcome", "success")
                .timer()
                .count()).isEqualTo(1);
    }
}
