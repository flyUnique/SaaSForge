package io.saasforge.contract.application;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.port.FormalContractSourceProof.Attempt;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/** Checks the original accepted generation and its live attempt after the instance has been locked. */
public final class ContractGenerationAttemptFence {
    private final AsyncJobRepository jobs;
    private final Clock clock;

    public ContractGenerationAttemptFence(AsyncJobRepository jobs, Clock clock) {
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    Instant lockJob(SecurityContext context, Long instanceId, Attempt attempt, boolean requiresSigning) {
        if (context.authMethod() != AuthenticationMethod.SYSTEM_EXECUTION || context.actor().actorType() != PrincipalType.SYSTEM
                || context.actor().actorId() != null || !("async_job:" + attempt.jobId()).equals(context.executionReference())) {
            throw denied();
        }
        return requireCurrent(context.tenantId(), context.appId(), instanceId, attempt, true, requiresSigning);
    }

    public Instant requireCurrent(Long tenantId, Long sourceAppId, Long instanceId, Attempt attempt, boolean lock,
            boolean requiresSigning) {
        var job = (lock ? jobs.findByIdForUpdate(tenantId, sourceAppId, attempt.jobId())
                : jobs.findById(tenantId, sourceAppId, attempt.jobId())).orElseThrow(ContractGenerationAttemptFence::denied);
        String instance = instanceId.toString();
        if (job.executionScope() != ExecutionScope.APP || !tenantId.equals(job.tenantId())
                || !sourceAppId.equals(job.sourceAppId()) || !attempt.jobId().equals(job.jobId())
                || job.status() != AsyncJobStatus.RUNNING || job.triggerMode() != AsyncJobTriggerMode.SCHEDULED
                || job.attempts() != attempt.number() || !attempt.startedAt().equals(job.startedAt())
                || job.cancellationRequestedAt() != null || !ContractApplicationService.GENERATE_JOB_TYPE.equals(job.jobType())
                || !ContractApplicationService.INSTANCE_BIZ_TYPE.equals(job.bizType()) || !instance.equals(job.bizId())
                || !instance.equals(job.payload().get("contractInstanceId"))
                || !(job.payload().get("startSigning") instanceof Boolean startSigning)
                || requiresSigning && !startSigning
                || !ContractApplicationService.generateJobKey(instanceId).equals(job.idempotencyKey())) {
            throw denied();
        }
        var now = clock.instant();
        var limit = now.plusSeconds(60);
        var deadline = job.timeoutAt() == null || limit.isBefore(job.timeoutAt()) ? limit : job.timeoutAt();
        requireLive(deadline);
        return deadline;
    }

    void requireLive(Instant deadline) {
        if (!deadline.isAfter(clock.instant())) throw denied();
    }

    private static ContractException denied() {
        return ContractException.instanceConflict("Contract generation attempt is no longer authorized");
    }
}
