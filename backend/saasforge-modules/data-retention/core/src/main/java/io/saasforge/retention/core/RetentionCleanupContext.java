package io.saasforge.retention.core;

import java.time.Instant;
import java.util.Objects;

public record RetentionCleanupContext(
        Long tenantId,
        Long sourceAppId,
        Long currentJobId,
        Instant now,
        Instant cutoff,
        boolean dryRun,
        RetentionResourceScope resourceScope
) {
    public RetentionCleanupContext {
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        Objects.requireNonNull(resourceScope, "resourceScope must not be null");
        if ((resourceScope == RetentionResourceScope.APP && (sourceAppId == null || sourceAppId <= 0))
                || (resourceScope != RetentionResourceScope.APP && sourceAppId != null)) {
            throw new IllegalArgumentException("App resources require an App; tenant and platform resources have no source App");
        }
        Objects.requireNonNull(now, "now must not be null");
        Objects.requireNonNull(cutoff, "cutoff must not be null");
    }
}
