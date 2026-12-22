package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.reporting.application.execution.ReportExecutionWorkerService;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ReportExecutionAsyncJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = "REPORT_EXECUTION";
    public static final String BIZ_TYPE = "report-execution";

    private static final Set<String> PAYLOAD_KEYS = Set.of("executionId", "sourceAppCode");

    private final ReportExecutionWorkerService workerService;

    public ReportExecutionAsyncJobHandler(ReportExecutionWorkerService workerService) {
        this.workerService = Objects.requireNonNull(workerService, "workerService");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        if (!trustedJob(job)) {
            return AsyncJobResult.permanentFailure("REPORT_ASYNC_JOB_IDENTITY_MISMATCH",
                    Map.of("errorCode", "REPORT_ASYNC_JOB_IDENTITY_MISMATCH"));
        }
        Long executionId = parseId(job.bizId());
        String sourceAppCode = (String) job.payload().get("sourceAppCode");
        try {
            ReportExecutionWorkerService.WorkerResult result = workerService.execute(
                    job.sourceAppId(), job.tenantId(), executionId, job.jobId(), sourceAppCode, job.attempts());
            if (result.succeeded()) {
                return AsyncJobResult.success(Map.of(
                        "executionId", result.executionId().toString(),
                        "snapshotId", result.snapshotId().toString(),
                        "payloadDigest", result.payloadDigest()));
            }
            return new AsyncJobResult(AsyncJobResultOutcome.FAILED,
                result.retryable(),
                Map.of("errorCode", result.errorCode()),
                result.errorMessage(),
                null,
                null);
        } catch (RuntimeException exception) {
            return new AsyncJobResult(AsyncJobResultOutcome.FAILED,
                false,
                Map.of("errorCode", "REPORT_INTERNAL_FAILURE"),
                "REPORT_INTERNAL_FAILURE",
                null,
                null);
        }
    }

    private static boolean trustedJob(AsyncJob job) {
        if (job == null
                || !JOB_TYPE.equals(job.jobType())
                || !BIZ_TYPE.equals(job.bizType())
                || !positive(job.tenantId())
                || !positive(job.sourceAppId())
                || !positive(job.jobId())
                || job.bizId() == null
                || !PAYLOAD_KEYS.equals(job.payload().keySet())) {
            return false;
        }
        Object executionId = job.payload().get("executionId");
        Object sourceAppCode = job.payload().get("sourceAppCode");
        return executionId instanceof String text
                && text.equals(job.bizId())
                && parseId(text) != null
                && sourceAppCode instanceof String code
                && !code.isBlank();
    }

    private static boolean positive(Long value) {
        return value != null && value > 0;
    }

    private static Long parseId(String value) {
        try {
            return LongValueContract.positiveString(value, "executionId");
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
