package io.saasforge.externalautomation.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;

import java.util.Objects;
import java.util.Set;

public final class ExternalAutomationAsyncJobTimeoutHook implements AsyncJobHook {

    private static final Set<String> CHALLENGE_JOB_TYPES = Set.of(
            ExternalAccountVerifyJobHandler.JOB_TYPE,
            ExternalCollectionJobHandler.JOB_TYPE
    );

    private final ExternalAuthChallengeService challengeService;

    public ExternalAutomationAsyncJobTimeoutHook(ExternalAuthChallengeService challengeService) {
        this.challengeService = Objects.requireNonNull(challengeService, "challengeService must not be null");
    }

    @Override
    public void onFailed(AsyncJob job) {
        AsyncJob requiredJob = Objects.requireNonNull(job, "job must not be null");
        if (requiredJob.status() != AsyncJobStatus.TIMEOUT
                || !CHALLENGE_JOB_TYPES.contains(requiredJob.jobType())) {
            return;
        }
        challengeService.expireActiveChallengeForTimedOutJob(
                requiredJob.sourceAppId(), requiredJob.tenantId(),
                requiredJob.jobId(),
                timeoutReason(requiredJob)
        );
    }

    private static String timeoutReason(AsyncJob job) {
        return job.lastError() == null || job.lastError().isBlank()
                ? "ASYNC_JOB_TIMEOUT"
                : job.lastError();
    }
}
