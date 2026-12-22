package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.config.ReportingProperties;

import java.time.Duration;
import java.util.Objects;

public record ReportExecutionLimits(int maximumDatasetRows, int maximumRepeatRows, Duration deadline,
                                    boolean forceRefreshDatasets, boolean formal) {
    public ReportExecutionLimits { if (maximumDatasetRows <= 0 || maximumRepeatRows <= 0) throw new IllegalArgumentException("execution limits must be positive"); deadline = Objects.requireNonNull(deadline); if (deadline.isNegative() || deadline.isZero()) throw new IllegalArgumentException("deadline must be positive"); }
    public static ReportExecutionLimits preview(ReportingProperties properties) {
        Objects.requireNonNull(properties, "properties");
        return new ReportExecutionLimits(
                properties.getLimits().getPreviewRowsPerDataset(),
                properties.getLimits().getMaximumRepeatRows(),
                properties.getLimits().getPreviewTimeout(),
                false,
                false
        );
    }
    public static ReportExecutionLimits formal(ReportingProperties properties) {
        Objects.requireNonNull(properties, "properties");
        return new ReportExecutionLimits(
                Integer.MAX_VALUE,
                properties.getLimits().getMaximumRepeatRows(),
                properties.getRuntime().getExecutionTimeout(),
                true,
                true
        );
    }
}
