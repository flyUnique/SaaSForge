package io.saasforge.asynctask.adapter.transaction;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobNotFoundException;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobStateConflictException;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparationRegistry;
import io.saasforge.asynctask.port.AsyncJobRepository;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public final class TransactionalAsyncJobCancellationService {

    private final AsyncJobRepository repository;
    private final AsyncJobWaitingCallbackPreparationRegistry registry;
    private final AsyncJobResultTransitionService transitionService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public TransactionalAsyncJobCancellationService(
            AsyncJobRepository repository,
            AsyncJobWaitingCallbackPreparationRegistry registry,
            Clock clock,
            TransactionTemplate transactionTemplate
    ) {
        this(repository, registry, null, clock, transactionTemplate);
    }

    public TransactionalAsyncJobCancellationService(
            AsyncJobRepository repository,
            AsyncJobWaitingCallbackPreparationRegistry registry,
            AsyncJobResultTransitionService transitionService,
            Clock clock,
            TransactionTemplate transactionTemplate
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.transitionService = transitionService;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.transactionTemplate = Objects.requireNonNull(transactionTemplate, "transactionTemplate must not be null");
    }

    public AsyncJob cancel(Long tenantId, Long sourceAppId, Long jobId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        CancellationResult result = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
            Long requiredJobId = Objects.requireNonNull(jobId, "jobId must not be null");
            AsyncJob job = repository.findByIdForUpdate(requiredTenantId, sourceAppId, requiredJobId)
                    .filter(current -> current.executionScope() == io.saasforge.security.ExecutionScope.APP
                            && requiredTenantId.equals(current.tenantId()) && sourceAppId.equals(current.sourceAppId()))
                    .orElseThrow(() -> new AsyncJobNotFoundException(requiredJobId));
            long expectedVersionNo = job.versionNo();
            Instant now = clock.instant();
            AsyncJobStatus previousStatus = job.status();
            if (job.status() == AsyncJobStatus.WAITING_CALLBACK) {
                registry.find(job.jobType()).ifPresent(hook -> hook.cancel(job, now));
            }
            try {
                job.requestCancellation(now);
            } catch (IllegalStateException ex) {
                throw AsyncJobStateConflictException.cancel(requiredJobId, ex);
            }
            if (!repository.updateIfVersionMatches(job, expectedVersionNo)) {
                throw new org.springframework.dao.OptimisticLockingFailureException("async job changed concurrently");
            }
            return new CancellationResult(
                    job,
                    previousStatus != AsyncJobStatus.CANCELLED && job.status() == AsyncJobStatus.CANCELLED
            );
        }), "transaction returned no async job");
        if (result.becameTerminalCancelled() && transitionService != null) {
            transitionService.dispatchCancelledAfterPersistence(result.job());
        }
        return result.job();
    }

    private record CancellationResult(AsyncJob job, boolean becameTerminalCancelled) {
    }
}
