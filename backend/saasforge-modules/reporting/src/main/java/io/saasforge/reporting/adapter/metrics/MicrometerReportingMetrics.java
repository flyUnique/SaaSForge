package io.saasforge.reporting.adapter.metrics;

import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.plan.ReportPlanNodeType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Objects;

public final class MicrometerReportingMetrics implements ReportingMetrics {

    private final MeterRegistry registry;

    public MicrometerReportingMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public void execution(ReportExecutionStatus status, ReportTriggerType triggerType) {
        Counter.builder("saasforge.reporting.execution")
                .tag("status", required(status).name())
                .tag("trigger_type", required(triggerType).name())
                .register(registry)
                .increment();
    }

    @Override
    public void executionDuration(ReportExecutionStatus status, ReportTriggerType triggerType, Duration duration) {
        Timer.builder("saasforge.reporting.execution.duration")
                .tag("status", required(status).name())
                .tag("trigger_type", required(triggerType).name())
                .register(registry)
                .record(required(duration));
    }

    @Override
    public void nodeDuration(ReportPlanNodeType nodeType, Duration duration) {
        Timer.builder("saasforge.reporting.node.duration")
                .tag("node_type", required(nodeType).name())
                .register(registry)
                .record(required(duration));
    }

    @Override
    public void stageDuration(Stage stage, Duration duration) {
        Timer.builder("saasforge.reporting.stage.duration")
                .tag("stage", required(stage).name())
                .register(registry)
                .record(required(duration));
    }

    @Override
    public void resources(Resource resource, long count) {
        if (count >= 0) {
            DistributionSummary.builder("saasforge.reporting.resources")
                    .tag("resource", required(resource).name())
                    .register(registry).record(count);
        }
    }

    @Override
    public void datasetRows(long rows) {
        recordSummary("saasforge.reporting.dataset.rows", rows);
    }

    @Override
    public void repeatRows(long rows) {
        recordSummary("saasforge.reporting.repeat.rows", rows);
    }

    @Override
    public void previewRejected(PreviewRejection reason) {
        Counter.builder("saasforge.reporting.preview.rejected")
                .tag("reason", required(reason).name())
                .register(registry)
                .increment();
    }

    @Override
    public void cache(CacheOutcome outcome) {
        Counter.builder("saasforge.reporting.cache")
                .tag("outcome", required(outcome).name())
                .register(registry)
                .increment();
    }

    @Override
    public void snapshotBytes(long bytes) {
        recordSummary("saasforge.reporting.snapshot.bytes", bytes);
    }

    @Override
    public void queueWait(ReportTriggerType triggerType, Duration duration) {
        Timer.builder("saasforge.reporting.queue.wait")
                .tag("trigger_type", required(triggerType).name())
                .register(registry)
                .record(required(duration));
    }

    private void recordSummary(String name, long amount) {
        if (amount < 0) {
            return;
        }
        DistributionSummary.builder(name).register(registry).record(amount);
    }

    private static <T> T required(T value) {
        return Objects.requireNonNull(value, "metric value");
    }
}
