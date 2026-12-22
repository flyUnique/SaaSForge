package io.saasforge.sandbox.adapter.metrics;

import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.port.SandboxMetrics;

import java.time.Duration;

public final class NoopSandboxMetrics implements SandboxMetrics {

    @Override
    public void recordOperation(
            String providerCode,
            SandboxOperationType operationType,
            String status,
            String errorCategory,
            Duration duration
    ) {
    }

    @Override
    public void recordActiveInstances(String providerCode, SandboxInstanceStatus status, long count) {
    }
}
