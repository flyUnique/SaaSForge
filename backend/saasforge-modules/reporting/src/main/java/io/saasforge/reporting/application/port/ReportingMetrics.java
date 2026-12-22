package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.plan.ReportPlanNodeType;

import java.time.Duration;

public interface ReportingMetrics {

    void execution(ReportExecutionStatus status, ReportTriggerType triggerType);

    void executionDuration(ReportExecutionStatus status, ReportTriggerType triggerType, Duration duration);

    void nodeDuration(ReportPlanNodeType nodeType, Duration duration);

    default void stageDuration(Stage stage, Duration duration) { }

    default void resources(Resource resource, long count) { }

    void datasetRows(long rows);

    void repeatRows(long rows);

    void previewRejected(PreviewRejection reason);

    void cache(CacheOutcome outcome);

    void snapshotBytes(long bytes);

    void queueWait(ReportTriggerType triggerType, Duration duration);

    enum Stage {
        QUERY,
        COMPUTE,
        SNAPSHOT_WRITE
    }

    enum Resource {
        DATASETS,
        CALCULATED_CELLS,
        GROUPS,
        SNAPSHOT_FILES
    }

    enum CacheOutcome {
        HIT,
        MISS,
        DEGRADED
    }

    enum PreviewRejection {
        PARAMETER_BYTES,
        PARAMETER_INVALID,
        REPORT_DEFINITION_TOO_LARGE,
        REPORT_MAXIMUM_DATASETS,
        REPORT_MAXIMUM_SHEETS,
        REPORT_MAXIMUM_DAG_NODES,
        REPORT_COMPILED_PLAN_TOO_LARGE,
        REPORT_VALIDATION_LIMIT_EXCEEDED,
        TIMEOUT,
        DATASET_ROWS,
        REPEAT_ROWS,
        LOOKUP_DUPLICATE_KEY,
        CANCELLED,
        DATASET_FAILURE
    }
}
