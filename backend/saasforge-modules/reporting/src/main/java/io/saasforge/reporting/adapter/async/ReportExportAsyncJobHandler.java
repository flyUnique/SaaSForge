package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.application.export.ReportExportWorkerService;
import io.saasforge.reporting.domain.export.ReportExportStatus;

import java.util.Map;
import java.util.Objects;

public final class ReportExportAsyncJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = ReportExportAttempt.JOB_TYPE;
    public static final String BIZ_TYPE = ReportExportAttempt.BIZ_TYPE;

    private final ReportExportWorkerService worker;

    public ReportExportAsyncJobHandler(ReportExportWorkerService worker) {
        this.worker = Objects.requireNonNull(worker, "worker");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        final ReportExportAttempt attempt;
        try {
            attempt = ReportExportAttempt.from(job);
        } catch (IllegalArgumentException invalidClaim) {
            return permanentFailure("REPORT_ASYNC_JOB_IDENTITY_MISMATCH");
        }
        try {
            ReportExportWorkerService.WorkerResult result = worker.execute(attempt);
            if (result.status() == ReportExportStatus.SUCCEEDED) {
                return AsyncJobResult.success(Map.of(
                        "exportId", result.exportId().toString(),
                        "fileCode", result.fileCode()));
            }
            if (result.retryable()) {
                return new AsyncJobResult(AsyncJobResultOutcome.FAILED,
                true,
                Map.of("errorCode", result.errorCode()),
                result.errorCode(),
                null,
                null);
            }
            return permanentFailure(result.errorCode());
        } catch (RuntimeException exception) {
            return permanentFailure("REPORT_INTERNAL_FAILURE");
        }
    }

    private static AsyncJobResult permanentFailure(String code) {
        return AsyncJobResult.permanentFailure(code, Map.of("errorCode", code));
    }
}
