package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;

import java.time.Duration;

public interface SandboxMetrics {

    void recordOperation(
            String providerCode,
            SandboxOperationType operationType,
            String status,
            String errorCategory,
            Duration duration);

    void recordActiveInstances(String providerCode, SandboxInstanceStatus status, long count);
}
