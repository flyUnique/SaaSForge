package io.saasforge.usage;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record UsageCompletion(UsageStatus status, Instant completedAt, String safeCode, List<UsageMeasurement> measurements) {
    public UsageCompletion {
        Objects.requireNonNull(status, "status");
        if (status == UsageStatus.STARTED) throw new IllegalArgumentException("completion must be terminal");
        Objects.requireNonNull(completedAt, "completedAt");
        safeCode = UsageContracts.safeCode(safeCode);
        measurements = UsageContracts.measurements(measurements);
    }
}
