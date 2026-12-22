package io.saasforge.iam.core.initialization;

import java.util.Map;
import java.util.Objects;

public record IamTenantAppInitializationResult(
        Long executionId,
        IamTenantAppInitializationExecutionStatus status,
        Map<String, Object> summary
) {
    public IamTenantAppInitializationResult {
        Objects.requireNonNull(executionId, "executionId must not be null");
        Objects.requireNonNull(status, "status must not be null");
        summary = Map.copyOf(Objects.requireNonNull(summary, "summary must not be null"));
    }
}
