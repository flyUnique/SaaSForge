package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.reporting.application.port.ReportAsyncJobPort;
import io.saasforge.security.PrincipalType;

import java.util.Map;
import java.util.Objects;

public final class AsyncTaskReportJobAdapter implements ReportAsyncJobPort {

    private final AsyncJobService jobService;
    private final AsyncJobControlService controlService;

    public AsyncTaskReportJobAdapter(AsyncJobService jobService, AsyncJobControlService controlService) {
        this.jobService = Objects.requireNonNull(jobService, "jobService");
        this.controlService = Objects.requireNonNull(controlService, "controlService");
    }

    @Override
    public Submission submit(SubmitRequest request) {
        SubmitRequest required = Objects.requireNonNull(request, "request");
        AsyncJob job = jobService.submitOrGet(new SubmitAsyncJobCommand(
                        required.tenantId(), required.sourceAppId(), ReportExecutionAsyncJobHandler.JOB_TYPE,
                        ReportExecutionAsyncJobHandler.BIZ_TYPE, required.executionId().toString(),
                        Map.of("executionId", required.executionId().toString(),
                                "sourceAppCode", required.sourceAppCode()),
                        required.maxAttempts(), required.idempotencyKey(), AsyncJobTriggerMode.THREAD,
                        0, required.timeout()),
                new AsyncJobRequester(PrincipalType.SYS_USER, required.principalId()));
        return new Submission(job.jobId(), parseExecutionId(job.bizId()));
    }

    @Override
    public void cancel(Long tenantId, Long sourceAppId, Long asyncJobId) {
        controlService.cancel(tenantId, sourceAppId, asyncJobId);
    }

    private static Long parseExecutionId(String value) {
        try {
            long parsed = Long.parseLong(value);
            if (parsed <= 0) throw new NumberFormatException();
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("async job bizId is not a report execution id", exception);
        }
    }
}
