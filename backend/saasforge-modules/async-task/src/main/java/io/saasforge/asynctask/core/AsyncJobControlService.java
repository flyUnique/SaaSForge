package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.util.Objects;
import java.util.function.Consumer;

public final class AsyncJobControlService {

    private static final Logger log = LoggerFactory.getLogger(AsyncJobControlService.class);

    private final AsyncJobRepository repository;
    private final java.util.function.Supplier<java.util.List<io.saasforge.asynctask.port.AsyncJobRetryGuard>> retryGuards;
    private final Clock clock;
    private final AsyncJobTrigger trigger;
    private final CancellationDelegate cancellationDelegate;
    private final AsyncJobResultTransitionService transitionService;

    public AsyncJobControlService(AsyncJobRepository repository, Clock clock, AsyncJobTrigger trigger) {
        this(repository, clock, trigger, (CancellationDelegate) null, null);
    }

    public AsyncJobControlService(
            AsyncJobRepository repository,
            Clock clock,
            AsyncJobTrigger trigger,
            AsyncJobResultTransitionService transitionService
    ) {
        this(repository, clock, trigger, null, transitionService);
    }

    public AsyncJobControlService(
            AsyncJobRepository repository,
            Clock clock,
            AsyncJobTrigger trigger,
            CancellationDelegate cancellationDelegate
    ) {
        this(repository, clock, trigger, cancellationDelegate, null);
    }

    public AsyncJobControlService(
            AsyncJobRepository repository,
            Clock clock,
            AsyncJobTrigger trigger,
            CancellationDelegate cancellationDelegate,
            AsyncJobResultTransitionService transitionService
    ) {
        this(repository, clock, trigger, cancellationDelegate, transitionService, java.util.List::of);
    }

    public AsyncJobControlService(
            AsyncJobRepository repository, Clock clock, AsyncJobTrigger trigger,
            CancellationDelegate cancellationDelegate, AsyncJobResultTransitionService transitionService,
            java.util.function.Supplier<java.util.List<io.saasforge.asynctask.port.AsyncJobRetryGuard>> retryGuards
    ) {
        this.retryGuards = Objects.requireNonNull(retryGuards, "retryGuards must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.trigger = Objects.requireNonNull(trigger, "trigger must not be null");
        this.cancellationDelegate = cancellationDelegate;
        this.transitionService = transitionService;
    }

    /** Requeue a persisted interrupted execution proven by a reconciliation contributor. */
    public boolean requeueInterruptedExecution(AsyncJob lockedJob, java.time.Instant businessDeadline) {
        Objects.requireNonNull(lockedJob, "lockedJob");
        long expectedVersion = lockedJob.versionNo();
        return lockedJob.requeueInterruptedExecution(clock.instant(),businessDeadline)
                && repository.updateIfVersionMatches(lockedJob,expectedVersion);
    }

    /** The reconciliation transaction has committed the exact Job before lifecycle hooks run. */
    public void dispatchInterruptedExecutionOutcome(AsyncJob job) {
        if (transitionService == null) return;
        switch (job.status()) {
            case CANCELLED -> transitionService.dispatchCancelledAfterPersistence(job);
            case FAILED, TIMEOUT -> transitionService.dispatchFailedAfterPersistence(job);
            default -> { }
        }
    }

    public AsyncJob awaitInput(Long tenantId, Long sourceAppId, Long jobId, String description) {
        AsyncJob job = mutate(tenantId, sourceAppId, jobId, current ->
                current.markWaitingInput(description, current.resultPayload(), clock.instant()));
        logControl("AWAIT_INPUT", job);
        return job;
    }

    /** Park this exact attempt in the transaction that commits the domain's input checkpoint. */
    public void awaitRunningInput(AsyncJob claimed, int attempt, AsyncJobResult result) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || result.outcome() != AsyncJobResultOutcome.WAITING_INPUT) {
            throw new IllegalStateException("parking a running job requires the owning input transaction");
        }
        var current = repository.findByIdForUpdate(claimed.tenantId(), claimed.sourceAppId(), claimed.jobId())
                .orElseThrow(() -> new AsyncJobNotFoundException(claimed.jobId()));
        var now = clock.instant();
        if (current.executionScope() != claimed.executionScope() || !current.tenantId().equals(claimed.tenantId())
                || !Objects.equals(current.sourceAppId(), claimed.sourceAppId()) || !current.jobId().equals(claimed.jobId())
                || current.status() != AsyncJobStatus.RUNNING || current.attempts() != attempt
                || current.cancellationRequestedAt() != null
                || current.timeoutAt() != null && !current.timeoutAt().isAfter(now)) {
            throw new IllegalStateException("async job input wait no longer owns the running attempt");
        }
        long version = current.versionNo();
        current.markWaitingInput(result.errorMessage(), result.resultPayload(), now);
        if (!repository.updateIfVersionMatches(current, version)) {
            throw new OptimisticLockingFailureException("async job changed before input wait");
        }
        if (transitionService != null) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        transitionService.dispatchHooksAfterPersistence(current, result);
                    } catch (RuntimeException exception) {
                        log.warn("asyncJobInputWaitHookFailed jobId={} errorType={}", current.jobId(),
                                exception.getClass().getSimpleName());
                    }
                }
            });
        }
    }

    public AsyncJob resumeWaitingInput(Long tenantId, Long sourceAppId, Long jobId) {
        boolean[] shouldTrigger = {false};
        boolean[] becameTimedOut = {false};
        AsyncJob job = mutate(tenantId, sourceAppId, jobId, current -> {
            var now = clock.instant();
            if (current.timeoutAt() != null && !current.timeoutAt().isAfter(now)) {
                current.markTimedOut("ASYNC_INPUT_TIMEOUT", now);
                shouldTrigger[0] = false;
                becameTimedOut[0] = true;
                return;
            }
            AsyncJobTrigger.requireSupported(trigger, current.triggerMode());
            current.markPendingFromInput(now);
            shouldTrigger[0] = true;
        });
        if (becameTimedOut[0] && transitionService != null) {
            transitionService.dispatchFailedAfterPersistence(job);
        }
        if (shouldTrigger[0]) {
            trigger.trigger(job);
        }
        logControl("RESUME_WAITING_INPUT", job);
        return job;
    }

    public AsyncJob retry(Long tenantId, Long sourceAppId, Long jobId) {
        AsyncJob job = mutate(tenantId, sourceAppId, jobId, current -> {
            AsyncJobTrigger.requireSupported(trigger, current.triggerMode());
            retryGuards.get().forEach(guard -> guard.requireRetryable(current));
            var now = clock.instant();
            try {
                current.retry(now);
            } catch (IllegalStateException ex) {
                throw AsyncJobStateConflictException.retry(jobId, ex);
            }
        });
        trigger.trigger(job);
        logControl("RETRY", job);
        return job;
    }

    public AsyncJob cancel(Long tenantId, Long sourceAppId, Long jobId) {
        findJob(tenantId, sourceAppId, jobId);
        if (cancellationDelegate != null) {
            AsyncJob job = cancellationDelegate.cancel(tenantId, sourceAppId, jobId);
            logControl("CANCEL", job);
            return job;
        }
        CancellationResult result = cancelDirectly(tenantId, sourceAppId, jobId);
        if (result.becameTerminalCancelled() && transitionService != null) {
            transitionService.dispatchCancelledAfterPersistence(result.job());
        }
        logControl("CANCEL", result.job());
        return result.job();
    }

    public AsyncJob retryPlatform(Long jobId) {
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob job = repository.findPlatformById(Objects.requireNonNull(jobId, "jobId must not be null"))
                    .filter(current -> current.executionScope() == io.saasforge.security.ExecutionScope.PLATFORM
                            && current.sourceAppId() == null)
                    .orElseThrow(() -> new AsyncJobNotFoundException(jobId));
            long expectedVersionNo = job.versionNo();
            AsyncJobTrigger.requireSupported(trigger, job.triggerMode());
            retryGuards.get().forEach(guard -> guard.requireRetryable(job));
            try {
                job.retry(clock.instant());
            } catch (IllegalStateException ex) {
                throw AsyncJobStateConflictException.retry(jobId, ex);
            }
            if (repository.updateIfVersionMatches(job, expectedVersionNo)) {
                trigger.trigger(job);
                logControl("RETRY_PLATFORM", job);
                return job;
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }

    private CancellationResult cancelDirectly(Long tenantId, Long sourceAppId, Long jobId) {
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob job = findJob(tenantId, sourceAppId, jobId);
            AsyncJobStatus previousStatus = job.status();
            long expectedVersionNo = job.versionNo();
            try {
                job.cancel(clock.instant());
            } catch (IllegalStateException ex) {
                throw AsyncJobStateConflictException.cancel(jobId, ex);
            }
            if (repository.updateIfVersionMatches(job, expectedVersionNo)) {
                return new CancellationResult(
                        job,
                        previousStatus != AsyncJobStatus.CANCELLED && job.status() == AsyncJobStatus.CANCELLED
                );
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }

    public AsyncJobPage page(AsyncJobPageQuery query) {
        return repository.page(Objects.requireNonNull(query, "query must not be null"));
    }

    public AsyncJobSummary.Page pageVisibleSummaries(AsyncJobPageQuery query) {
        return repository.pageVisibleSummaries(Objects.requireNonNull(query, "query must not be null"));
    }

    public boolean deleteTerminal(Long tenantId, Long sourceAppId, Long jobId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob job = findJob(tenantId, sourceAppId, jobId);
            if (!isTerminal(job.status())) {
                throw new IllegalStateException("only terminal async job can be deleted");
            }
            if (repository.deleteIfVersionMatches(tenantId, sourceAppId, job.jobId(), job.versionNo())) {
                logControl("DELETE_TERMINAL", job);
                return true;
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }

    public boolean deletePlatformTerminal(Long jobId) {
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob job = repository.findPlatformById(jobId)
                    .orElseThrow(() -> new IllegalArgumentException("platform async job not found"));
            if (!isTerminal(job.status())) {
                throw new IllegalStateException("only terminal async job can be deleted");
            }
            if (repository.deletePlatformIfVersionMatches(jobId, job.versionNo())) {
                logControl("DELETE_TERMINAL", job);
                return true;
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }

    public boolean isWaitingInput(Long tenantId, Long sourceAppId, Long jobId) {
        return findJob(tenantId, sourceAppId, jobId).status() == AsyncJobStatus.WAITING_INPUT;
    }

    /** Idempotently closes a waiting interactive task when its associated secret input has expired. */
    public AsyncJob timeoutWaitingInput(Long tenantId, Long sourceAppId, Long jobId, String reason) {
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob job = findJob(tenantId, sourceAppId, jobId);
            if (job.status() != AsyncJobStatus.WAITING_INPUT) {
                logControl("TIMEOUT_WAITING_INPUT_SKIPPED", job);
                return job;
            }
            long expectedVersionNo = job.versionNo();
            job.markTimedOut(Objects.requireNonNull(reason, "reason must not be null"), clock.instant());
            if (repository.updateIfVersionMatches(job, expectedVersionNo)) {
                if (transitionService != null) {
                    transitionService.dispatchFailedAfterPersistence(job);
                }
                logControl("TIMEOUT_WAITING_INPUT", job);
                return job;
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }

    private AsyncJob mutate(Long tenantId, Long sourceAppId, Long jobId, Consumer<AsyncJob> change) {
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob job = findJob(tenantId, sourceAppId, jobId);
            long expectedVersionNo = job.versionNo();
            change.accept(job);
            if (repository.updateIfVersionMatches(job, expectedVersionNo)) {
                return job;
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }

    private AsyncJob findJob(Long tenantId, Long sourceAppId, Long jobId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        return repository.findById(tenantId, sourceAppId, Objects.requireNonNull(jobId, "jobId must not be null"))
                .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP
                        && tenantId.equals(job.tenantId()) && sourceAppId.equals(job.sourceAppId()))
                .orElseThrow(() -> new AsyncJobNotFoundException(jobId));
    }

    private static void logControl(String action, AsyncJob job) {
        log.info(
                "asyncJobControl action={} tenantId={} sourceAppId={} jobId={} jobType={} bizType={} bizId={} status={} traceId={}",
                action,
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.jobType(),
                job.bizType(),
                job.bizId(),
                job.status(),
                job.traceId()
        );
    }

    private static boolean isTerminal(AsyncJobStatus status) {
        return status == AsyncJobStatus.SUCCEEDED
                || status == AsyncJobStatus.FAILED
                || status == AsyncJobStatus.TIMEOUT
                || status == AsyncJobStatus.CANCELLED;
    }

    @FunctionalInterface
    public interface CancellationDelegate {

        AsyncJob cancel(Long tenantId, Long sourceAppId, Long jobId);
    }

    private record CancellationResult(AsyncJob job, boolean becameTerminalCancelled) {
    }
}
