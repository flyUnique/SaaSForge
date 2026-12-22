package io.saasforge.reporting.adapter.async;

import io.saasforge.reporting.application.port.ReportAsyncJobPort;
import io.saasforge.reporting.application.port.ReportExecutionDispatchPort;

import java.util.Objects;

public final class AsyncTaskReportExecutionDispatchAdapter implements ReportExecutionDispatchPort {

    private final ReportAsyncJobPort asyncJobs;

    public AsyncTaskReportExecutionDispatchAdapter(ReportAsyncJobPort asyncJobs) {
        this.asyncJobs = Objects.requireNonNull(asyncJobs, "asyncJobs");
    }

    @Override
    public Submission submit(SubmitRequest request) {
        ReportAsyncJobPort.Submission submission = asyncJobs.submit(new ReportAsyncJobPort.SubmitRequest(
                request.executionId(),
                request.sourceAppId(),
                request.sourceAppCode(),
                request.tenantId(),
                request.executionPrincipalId(),
                request.reportVersionId(),
                request.idempotencyKey(),
                request.triggerType(),
                request.maximumAttempts(),
                request.timeout()));
        return new Submission(submission.asyncJobId(), submission.executionId());
    }

    @Override
    public void cancel(Long tenantId, Long sourceAppId, Long asyncJobId) {
        asyncJobs.cancel(tenantId, sourceAppId, asyncJobId);
    }
}
