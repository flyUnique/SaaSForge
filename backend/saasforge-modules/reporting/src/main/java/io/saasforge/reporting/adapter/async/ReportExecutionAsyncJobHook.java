package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.reporting.application.execution.ReportExecutionWorkerService;

import java.util.Objects;

public final class ReportExecutionAsyncJobHook implements AsyncJobHook {

    private final ReportExecutionWorkerService workerService;

    public ReportExecutionAsyncJobHook(ReportExecutionWorkerService workerService) {
        this.workerService = Objects.requireNonNull(workerService, "workerService");
    }

    @Override
    public void onFailed(AsyncJob job) {
        if (!terminalReportJob(job)) return;
        Object sourceAppCode = job.payload().get("sourceAppCode");
        if (!(sourceAppCode instanceof String code) || code.isBlank()) {
            return;
        }
        workerService.failTerminal(job.sourceAppId(), job.tenantId(), Long.valueOf(job.bizId()),
                job.jobId(), errorCode(job), boundedMessage(job.lastError()), job.traceId(), code);
    }

    @Override
    public void onRetryScheduled(AsyncJob job) {
        // The execution remains RUNNING while async-task owns the retry schedule.
    }

    private static boolean terminalReportJob(AsyncJob job) {
        if (job == null
                || job.status() != AsyncJobStatus.FAILED && job.status() != AsyncJobStatus.TIMEOUT
                || !ReportExecutionAsyncJobHandler.JOB_TYPE.equals(job.jobType())
                || !ReportExecutionAsyncJobHandler.BIZ_TYPE.equals(job.bizType())
                || job.bizId() == null || !job.bizId().matches("[1-9][0-9]*")) {
            return false;
        }
        return job.jobId() != null && job.jobId() > 0
                && job.tenantId() != null && job.tenantId() > 0
                && job.sourceAppId() != null && job.sourceAppId() > 0;
    }

    private static String errorCode(AsyncJob job) {
        Object value = job.resultPayload().get("errorCode");
        if (value instanceof String code && code.matches("REPORT_[A-Z0-9_]{1,120}")) {
            return code;
        }
        return "REPORT_INTERNAL_FAILURE";
    }

    private static String boundedMessage(String value) {
        if (value == null || value.isBlank()) return "REPORT_ASYNC_JOB_FAILED";
        String sanitized = value.strip().replaceAll("[\\r\\n\\t]+", " ");
        if (!sanitized.matches("REPORT_[A-Z0-9_ ]{1,480}")) return "REPORT_ASYNC_JOB_FAILED";
        return sanitized.substring(0, Math.min(sanitized.length(), 500));
    }
}
