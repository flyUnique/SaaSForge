package io.saasforge.metadatarelease.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadatarelease.port.PreparationExecutionPort;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.util.Objects;

/** Uses the native task lock and actual requester/attempt facts, never a substituted SYSTEM principal. */
public final class AsyncJobPreparationExecutionAdapter implements PreparationExecutionPort {
    private final AsyncJobRepository jobs;
    private final Clock clock;

    public AsyncJobPreparationExecutionAdapter(AsyncJobRepository jobs,Clock clock) {
        this.jobs = Objects.requireNonNull(jobs,"jobs");
        this.clock = Objects.requireNonNull(clock,"clock");
    }

    @Override public void requireCurrent(Execution execution,boolean lock) {
        requireCurrentJob(execution, lock);
    }

    /** Resolve the initiating session against the same job row checked by this fence. */
    public AsyncJob requireCurrentJob(Execution execution, boolean lock) {
        Objects.requireNonNull(execution,"execution");
        if (lock && !TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("METADATA_RELEASE_EXECUTION_LOCK_REQUIRES_TRANSACTION");
        var access = execution.access();
        var job = (lock ? jobs.findByIdForUpdate(access.operationTenantId(),execution.jobId())
                : jobs.findById(access.operationTenantId(),access.appId(),execution.jobId()))
                .orElseThrow(AsyncJobPreparationExecutionAdapter::stale);
        if (job.executionScope() != ExecutionScope.APP || !access.operationTenantId().equals(job.tenantId()) || !access.appId().equals(job.sourceAppId())
                || !execution.jobId().equals(job.jobId()) || job.status() != AsyncJobStatus.RUNNING || execution.attempt() != job.attempts()
                || job.cancellationRequestedAt() != null || (job.timeoutAt() != null && !clock.instant().isBefore(job.timeoutAt()))
                || !MetadataReleaseInstallJobHandler.JOB_TYPE.equals(job.jobType()) || !MetadataReleaseInstallJobHandler.BIZ_TYPE.equals(job.bizType())
                || !execution.installationId().toString().equals(job.bizId()) || execution.planRevision() != io.saasforge.common.json.LongValueContract.positiveString(job.payload().get("planRevision"),"planRevision")
                || access.actor().type() != PrincipalType.SYS_USER || job.requestedBy().actorType() != PrincipalType.SYS_USER
                || !access.actor().id().equals(job.requestedBy().actorId())) throw stale();
        return job;
    }

    private static IllegalStateException stale() { return new IllegalStateException("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT"); }
}
