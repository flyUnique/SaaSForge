package io.saasforge.bi.application.port;

import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.version.BiResourceType;

import java.time.Duration;

public enum NoopBiMetrics implements BiMetrics {
    INSTANCE;

    @Override
    public void recordDashboardQuery(QueryOutcome outcome, Duration duration) {
        // no-op fallback when Micrometer is not configured
    }

    @Override
    public void recordDatasetQuery(QueryOutcome outcome, Duration duration) {
        // no-op fallback when Micrometer is not configured
    }

    @Override
    public void recordCache(CacheOutcome outcome) {
        // no-op fallback when Micrometer is not configured
    }

    @Override
    public void recordCacheDegraded() {
        // no-op fallback when Micrometer is not configured
    }

    @Override
    public void recordWidget(
            WidgetOutcome outcome,
            BiChartType chartType,
            ErrorClass errorClass
    ) {
        // no-op fallback when Micrometer is not configured
    }

    @Override
    public void recordValidation(BiResourceType resourceType, ValidationOutcome outcome) {
        // no-op fallback when Micrometer is not configured
    }

    @Override
    public void recordPublish(BiResourceType resourceType, PublishOutcome outcome) {
        // no-op fallback when Micrometer is not configured
    }
}
