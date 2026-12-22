package io.saasforge.bi.adapter.metrics;

import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.version.BiResourceType;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class MicrometerBiMetrics implements BiMetrics {

    private final MeterRegistry registry;

    public MicrometerBiMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public void recordDashboardQuery(QueryOutcome outcome, Duration duration) {
        registry.timer("saasforge.bi.dashboard.query",
                List.of(Tag.of("outcome", outcome.name()))).record(duration);
    }

    @Override
    public void recordDatasetQuery(QueryOutcome outcome, Duration duration) {
        registry.timer("saasforge.bi.dataset.query",
                List.of(Tag.of("outcome", outcome.name()))).record(duration);
    }

    @Override
    public void recordCache(CacheOutcome outcome) {
        registry.counter("saasforge.bi.cache",
                List.of(Tag.of("outcome", outcome.name()))).increment();
    }

    @Override
    public void recordCacheDegraded() {
        recordCache(CacheOutcome.DEGRADED);
    }

    @Override
    public void recordWidget(WidgetOutcome outcome, BiChartType chartType, ErrorClass errorClass) {
        registry.counter("saasforge.bi.widget", List.of(
                Tag.of("status", outcome.name()),
                Tag.of("chart_type", chartType.name()),
                Tag.of("error_class", errorClass.name()))).increment();
    }

    @Override
    public void recordValidation(BiResourceType resourceType, ValidationOutcome outcome) {
        registry.counter("saasforge.bi.validation", List.of(
                Tag.of("resource_type", resourceType.name()),
                Tag.of("outcome", outcome.name()))).increment();
    }

    @Override
    public void recordPublish(BiResourceType resourceType, PublishOutcome outcome) {
        registry.counter("saasforge.bi.publish", List.of(
                Tag.of("resource_type", resourceType.name()),
                Tag.of("outcome", outcome.name()))).increment();
    }
}
