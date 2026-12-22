package io.saasforge.reporting.adapter.metrics;

import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.plan.ReportPlanNodeType;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerReportingMetricsTest {

    @Test
    void stageDurationsAndResourcesHaveOnlyBoundedTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ReportingMetrics metrics = new MicrometerReportingMetrics(registry);
        metrics.stageDuration(ReportingMetrics.Stage.QUERY, Duration.ofMillis(12));
        metrics.stageDuration(ReportingMetrics.Stage.COMPUTE, Duration.ofMillis(7));
        metrics.stageDuration(ReportingMetrics.Stage.SNAPSHOT_WRITE, Duration.ofMillis(4));
        metrics.resources(ReportingMetrics.Resource.CALCULATED_CELLS, 5000);
        metrics.resources(ReportingMetrics.Resource.SNAPSHOT_FILES, 3);

        assertThat(registry.get("saasforge.reporting.stage.duration").tag("stage", "QUERY")
                .timer().totalTime(java.util.concurrent.TimeUnit.MILLISECONDS)).isEqualTo(12);
        assertThat(registry.get("saasforge.reporting.resources").tag("resource", "CALCULATED_CELLS")
                .summary().totalAmount()).isEqualTo(5000);
        assertThat(registry.getMeters()).flatExtracting(meter -> meter.getId().getTags())
                .extracting(Tag::getKey).allMatch(Set.of("stage", "resource")::contains);
    }

    @Test
    void recordsEveryReportingMeterWithBoundedOperationalTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ReportingMetrics metrics = new MicrometerReportingMetrics(registry);

        metrics.execution(ReportExecutionStatus.SUCCEEDED, ReportTriggerType.API);
        metrics.executionDuration(ReportExecutionStatus.SUCCEEDED, ReportTriggerType.API,
                Duration.ofSeconds(2));
        metrics.nodeDuration(ReportPlanNodeType.DATASET, Duration.ofMillis(25));
        metrics.datasetRows(12);
        metrics.repeatRows(7);
        metrics.previewRejected(ReportingMetrics.PreviewRejection.PARAMETER_BYTES);
        metrics.cache(ReportingMetrics.CacheOutcome.DEGRADED);
        metrics.snapshotBytes(4096);
        metrics.queueWait(ReportTriggerType.API, Duration.ofMillis(300));

        assertThat(registry.getMeters()).extracting(meter -> meter.getId().getName())
                .containsExactlyInAnyOrder(
                        "saasforge.reporting.execution",
                        "saasforge.reporting.execution.duration",
                        "saasforge.reporting.node.duration",
                        "saasforge.reporting.dataset.rows",
                        "saasforge.reporting.repeat.rows",
                        "saasforge.reporting.preview.rejected",
                        "saasforge.reporting.cache",
                        "saasforge.reporting.snapshot.bytes",
                        "saasforge.reporting.queue.wait");
        Set<String> allowedTags = Set.of("status", "trigger_type", "node_type", "reason", "outcome");
        assertThat(registry.getMeters())
                .flatExtracting(meter -> meter.getId().getTags())
                .extracting(Tag::getKey)
                .allMatch(allowedTags::contains)
                .doesNotContain("tenantId", "userId", "principalId", "reportId", "executionId",
                        "slotKey", "errorMessage");
        assertThat(registry.get("saasforge.reporting.cache")
                .tag("outcome", "DEGRADED").counter().count()).isEqualTo(1);
        assertThat(registry.get("saasforge.reporting.preview.rejected")
                .tag("reason", "PARAMETER_BYTES").counter().count()).isEqualTo(1);
        assertThat(registry.get("saasforge.reporting.queue.wait")
                .tag("trigger_type", "API").timer().totalTime(java.util.concurrent.TimeUnit.MILLISECONDS))
                .isEqualTo(300);
    }

    @Test
    void zeroDistributionSamplesAreRecordedAndNegativeSamplesAreIgnored() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ReportingMetrics metrics = new MicrometerReportingMetrics(registry);

        metrics.datasetRows(0);
        metrics.repeatRows(0);
        metrics.repeatRows(-1);
        metrics.snapshotBytes(0);

        assertThat(registry.get("saasforge.reporting.dataset.rows").summary().count()).isEqualTo(1);
        assertThat(registry.get("saasforge.reporting.repeat.rows").summary().count()).isEqualTo(1);
        assertThat(registry.get("saasforge.reporting.snapshot.bytes").summary().count()).isEqualTo(1);
    }
}
