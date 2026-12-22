package io.saasforge.retention.adapter.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.saasforge.retention.core.RetentionAction;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

class MicrometerDataRetentionMetricsTest {

    @Test
    void recordsOnlyBoundedOperationalTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        DataRetentionMetrics metrics = new MicrometerDataRetentionMetrics(registry);

        metrics.recordRows("messaging-outbox", RetentionAction.DELETE, "applied", 3);
        metrics.recordBatchDuration("messaging-outbox", RetentionAction.DELETE, Duration.ofMillis(12));
        metrics.recordHeld("messaging-outbox", 1);
        metrics.recordBlocked("messaging-outbox", "reference", 2);
        metrics.recordRun("partial_failure", false);

        assertThat(registry.getMeters()).allSatisfy(meter -> {
            assertThat(meter.getId().getTags()).extracting(tag -> tag.getKey())
                    .doesNotContain("tenant", "tenant_id", "resource_id", "exception", "trace_id");
        });
        assertThat(registry.get("saasforge.data.retention.rows").counter().count()).isEqualTo(3);
        assertThat(registry.get("saasforge.data.retention.runs").counter().count()).isEqualTo(1);
    }
}
