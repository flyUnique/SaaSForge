package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.plan.ReportPlanNodeType;

import java.time.Duration;

public final class NoopReportingMetrics implements ReportingMetrics {

    @Override
    public void execution(ReportExecutionStatus status, ReportTriggerType triggerType) {
    }

    @Override
    public void executionDuration(ReportExecutionStatus status, ReportTriggerType triggerType, Duration duration) {
    }

    @Override
    public void nodeDuration(ReportPlanNodeType nodeType, Duration duration) {
    }

    @Override
    public void datasetRows(long rows) {
    }

    @Override
    public void repeatRows(long rows) {
    }

    @Override
    public void previewRejected(PreviewRejection reason) {
    }

    @Override
    public void cache(CacheOutcome outcome) {
    }

    @Override
    public void snapshotBytes(long bytes) {
    }

    @Override
    public void queueWait(ReportTriggerType triggerType, Duration duration) {
    }
}
