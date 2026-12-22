package io.saasforge.contract.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.contract.application.ContractGenerationApplicationService;

import java.util.Objects;

public final class ContractGenerateFailureHook implements AsyncJobHook {

    private final ContractGenerationApplicationService generationService;

    public ContractGenerateFailureHook(ContractGenerationApplicationService generationService) {
        this.generationService = Objects.requireNonNull(generationService, "generationService");
    }

    @Override
    public void onFailed(AsyncJob job) {
        if (!trustedTerminalJob(job)) {
            return;
        }
        try {
            generationService.markFailed(
                    job.tenantId(), job.sourceAppId(), Long.valueOf(job.bizId()));
        } catch (RuntimeException ignored) {
            // A best-effort Contract cleanup must never break the async job's terminal transition.
        }
    }

    private static boolean trustedTerminalJob(AsyncJob job) {
        if (job == null
                || job.status() != AsyncJobStatus.FAILED && job.status() != AsyncJobStatus.TIMEOUT
                || !ContractGenerateJobHandler.JOB_TYPE.equals(job.jobType())
                || !ContractGenerateJobHandler.BIZ_TYPE.equals(job.bizType())
                || !positive(job.tenantId())
                || !positive(job.sourceAppId())
                || !positive(job.jobId())
                || job.bizId() == null
                || !job.bizId().matches("[1-9][0-9]*")) {
            return false;
        }
        Object payloadId = job.payload().get("contractInstanceId");
        if (!(payloadId instanceof String text) || !job.bizId().equals(text)) {
            return false;
        }
        try {
            return Long.parseLong(text) > 0;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static boolean positive(Long value) {
        return value != null && value > 0;
    }
}
