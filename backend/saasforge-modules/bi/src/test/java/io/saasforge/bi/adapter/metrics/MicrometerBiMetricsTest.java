package io.saasforge.bi.adapter.metrics;

import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.domain.chart.BiChartType;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerBiMetricsTest {

    @Test
    void metricsUseOnlyBoundedEnumTagsWithoutTenantOrResourceIds() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MicrometerBiMetrics metrics = new MicrometerBiMetrics(registry);

        metrics.recordDashboardQuery(BiMetrics.QueryOutcome.SUCCESS, Duration.ofMillis(12));
        metrics.recordDatasetQuery(BiMetrics.QueryOutcome.ERROR, Duration.ofMillis(34));
        metrics.recordWidget(
                BiMetrics.WidgetOutcome.ERROR,
                BiChartType.BAR,
                BiMetrics.ErrorClass.QUERY_TIMEOUT);
        metrics.recordCache(BiMetrics.CacheOutcome.HIT);
        metrics.recordCacheDegraded();

        assertThat(registry.get("saasforge.bi.widget").counter().getId().getTags())
                .extracting(Tag::getKey)
                .containsExactlyInAnyOrder("status", "chart_type", "error_class");
        assertThat(registry.getMeters())
                .flatExtracting(meter -> meter.getId().getTags())
                .extracting(Tag::getKey)
                .doesNotContain("tenant_id", "tenantId", "resource_id", "dashboard_id");
    }
}
