package io.saasforge.sandbox.adapter.metrics;

import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerSandboxMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerSandboxMetrics metrics = new MicrometerSandboxMetrics(registry);

    @Test
    void recordsLowCardinalityOperationAndActiveInstanceMetrics() {
        metrics.recordOperation(
                "E2B",
                SandboxOperationType.PROCESS_WAIT,
                "succeeded",
                "acceptance-unknown",
                Duration.ofMillis(25));
        metrics.recordOperation(
                "bad provider/value with spaces",
                SandboxOperationType.FILE_READ,
                "non-standard",
                "bad-error",
                Duration.ofMillis(-1));
        metrics.recordActiveInstances("E2B", SandboxInstanceStatus.RUNNING, 3);

        assertThat(registry.counter(
                "saasforge.sandbox.operations",
                "provider", "e2b",
                "operation", "PROCESS_WAIT",
                "status", "SUCCEEDED",
                "error_category", "acceptance_unknown").count()).isEqualTo(1.0);
        assertThat(registry.counter(
                "saasforge.sandbox.operations",
                "provider", "unknown",
                "operation", "FILE_READ",
                "status", "UNKNOWN",
                "error_category", "unknown").count()).isEqualTo(1.0);
        assertThat(registry.find("saasforge.sandbox.instances.active")
                .tag("provider", "e2b")
                .tag("status", "RUNNING")
                .gauge()
                .value()).isEqualTo(3.0);
    }
}
