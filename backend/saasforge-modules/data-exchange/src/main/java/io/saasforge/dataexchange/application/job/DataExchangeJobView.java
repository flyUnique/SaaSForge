package io.saasforge.dataexchange.application.job;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;

import java.util.List;
import java.util.Map;
import java.util.Set;

public record DataExchangeJobView(
        Long jobId,
        String jobType,
        String bizType,
        String bizId,
        AsyncJobStatus status,
        int progressPercent,
        String progressDescription,
        List<DataExchangeJobStepView> steps,
        Map<String, Object> statistics,
        String lastError
) {

    public DataExchangeJobView {
        steps = steps == null ? List.of() : List.copyOf(steps);
        statistics = statistics == null ? Map.of() : Map.copyOf(statistics);
    }

    public static DataExchangeJobView from(AsyncJob job) {
        return new DataExchangeJobView(
                job.jobId(),
                job.jobType(),
                job.bizType(),
                job.bizId(),
                job.status(),
                job.progressPercent(),
                job.progressDescription(),
                job.steps().stream().map(DataExchangeJobStepView::from).toList(),
                safeStatistics(job.resultPayload()),
                null
        );
    }

    static Map<String, Object> safeStatistics(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return Map.of();
        }
        return payload.entrySet().stream()
                .filter(entry -> SAFE_STATISTICS_KEYS.contains(entry.getKey()))
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue
                ));
    }

    private static final Set<String> SAFE_STATISTICS_KEYS = Set.of(
            "businessOutcome",
            "templateVersionId",
            "resultFileCode",
            "errorReportFileCode",
            "rowCount",
            "validRows",
            "validatedRows",
            "succeededRows",
            "failedRows",
            "skippedRows",
            "succeeded",
            "failed",
            "skipped",
            "errorCount"
    );
}
