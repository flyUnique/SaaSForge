package io.saasforge.sandbox.application;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobTrigger;

import java.time.Duration;
import java.util.Objects;

public final class DefaultSandboxAsyncJobSubmitter implements SandboxAsyncJobSubmitter {

    public static final String JOB_TYPE = SandboxAsyncJobSubmission.JOB_TYPE;
    public static final String BIZ_TYPE = SandboxAsyncJobSubmission.BIZ_TYPE;
    private static final int MAX_ATTEMPTS = 3;

    private final AsyncJobService asyncJobService;
    private final AsyncJobTrigger deliveryTrigger;

    public DefaultSandboxAsyncJobSubmitter(AsyncJobService asyncJobService, AsyncJobTrigger deliveryTrigger) {
        this.asyncJobService = Objects.requireNonNull(asyncJobService, "asyncJobService must not be null");
        this.deliveryTrigger = Objects.requireNonNull(deliveryTrigger, "deliveryTrigger must not be null");
        AsyncJobTrigger.requireSupported(this.deliveryTrigger, AsyncJobTriggerMode.SCHEDULED);
    }

    @Override
    public void submit(SandboxAsyncJobSubmission submission) {
        SandboxAsyncJobSubmission requiredSubmission = Objects.requireNonNull(submission, "submission must not be null");
        AsyncJobTrigger.requireSupported(deliveryTrigger, AsyncJobTriggerMode.SCHEDULED);
        var job = asyncJobService.submitOrGet(new SubmitAsyncJobCommand(
                requiredSubmission.scope().tenantId(),
                requiredSubmission.scope().sourceAppId(),
                JOB_TYPE,
                BIZ_TYPE,
                requiredSubmission.operationId().toString(),
                requiredSubmission.payload(),
                MAX_ATTEMPTS,
                requiredSubmission.idempotencyKey(),
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofMinutes(15)
        ));
        deliveryTrigger.trigger(job);
    }
}
