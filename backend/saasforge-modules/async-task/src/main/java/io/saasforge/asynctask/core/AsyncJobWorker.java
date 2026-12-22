package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobExecutionStartContributor;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationCoordinator;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class AsyncJobWorker {

    private static final Logger log = LoggerFactory.getLogger(AsyncJobWorker.class);

    private final AsyncJobRepository repository;
    private final Supplier<List<AsyncJobHandler>> handlers;
    private final Supplier<List<AsyncJobExecutionStartContributor>> executionStartContributors;
    private final Clock clock;
    private final AsyncJobResultTransitionService transitionService;
    private final AsyncHookDispatcher hookDispatcher;
    private final AsyncJobMetrics metrics;
    private final Optional<AsyncJobWaitingCallbackPreparationCoordinator> waitingCallbackPreparationCoordinator;

    public AsyncJobWorker(
            AsyncJobRepository repository,
            List<AsyncJobHandler> handlers,
            Clock clock,
            Duration retryDelay
    ) {
        this(repository, handlers, clock, retryDelay, AsyncHookDispatcher.noop());
    }

    public AsyncJobWorker(
            AsyncJobRepository repository,
            List<AsyncJobHandler> handlers,
            Clock clock,
            Duration retryDelay,
            AsyncHookDispatcher hookDispatcher
    ) {
        this(repository, handlers, clock, retryDelay, hookDispatcher, AsyncJobMetrics.noop());
    }

    public AsyncJobWorker(
            AsyncJobRepository repository,
            List<AsyncJobHandler> handlers,
            Clock clock,
            Duration retryDelay,
            AsyncHookDispatcher hookDispatcher,
            AsyncJobMetrics metrics
    ) {
        this(
                repository,
                () -> handlers,
                clock,
                new AsyncJobResultTransitionService(clock, retryDelay, hookDispatcher),
                hookDispatcher,
                metrics,
                Optional.empty()
        );
    }


    public AsyncJobWorker(
            AsyncJobRepository repository,
            List<AsyncJobHandler> handlers,
            Clock clock,
            AsyncJobResultTransitionService transitionService,
            AsyncHookDispatcher hookDispatcher
    ) {
        this(repository, handlers, clock, transitionService, hookDispatcher, AsyncJobMetrics.noop());
    }

    public AsyncJobWorker(
            AsyncJobRepository repository,
            List<AsyncJobHandler> handlers,
            Clock clock,
            AsyncJobResultTransitionService transitionService,
            AsyncHookDispatcher hookDispatcher,
            AsyncJobMetrics metrics
    ) {
        this(repository, () -> handlers, clock, transitionService, hookDispatcher, metrics, Optional.empty());
    }

    public AsyncJobWorker(
            AsyncJobRepository repository,
            List<AsyncJobHandler> handlers,
            Clock clock,
            AsyncJobResultTransitionService transitionService,
            AsyncHookDispatcher hookDispatcher,
            AsyncJobMetrics metrics,
            AsyncJobWaitingCallbackPreparationCoordinator waitingCallbackPreparationCoordinator
    ) {
        this(
                repository,
                () -> handlers,
                clock,
                transitionService,
                hookDispatcher,
                metrics,
                Optional.of(Objects.requireNonNull(
                        waitingCallbackPreparationCoordinator,
                        "waitingCallbackPreparationCoordinator must not be null"
                ))
        );
    }

    public AsyncJobWorker(
            AsyncJobRepository repository,
            Supplier<List<AsyncJobHandler>> handlers,
            Clock clock,
            AsyncJobResultTransitionService transitionService,
            AsyncHookDispatcher hookDispatcher
    ) {
        this(repository, handlers, clock, transitionService, hookDispatcher, AsyncJobMetrics.noop());
    }

    public AsyncJobWorker(
            AsyncJobRepository repository,
            Supplier<List<AsyncJobHandler>> handlers,
            Clock clock,
            AsyncJobResultTransitionService transitionService,
            AsyncHookDispatcher hookDispatcher,
            AsyncJobMetrics metrics
    ) {
        this(repository, handlers, clock, transitionService, hookDispatcher, metrics, Optional.empty());
    }

    public AsyncJobWorker(
            AsyncJobRepository repository,
            Supplier<List<AsyncJobHandler>> handlers,
            Clock clock,
            AsyncJobResultTransitionService transitionService,
            AsyncHookDispatcher hookDispatcher,
            AsyncJobMetrics metrics,
            AsyncJobWaitingCallbackPreparationCoordinator waitingCallbackPreparationCoordinator
    ) {
        this(
                repository,
                handlers,
                clock,
                transitionService,
                hookDispatcher,
                metrics,
                Optional.of(Objects.requireNonNull(
                        waitingCallbackPreparationCoordinator,
                        "waitingCallbackPreparationCoordinator must not be null"
                ))
        );
    }

    private AsyncJobWorker(
            AsyncJobRepository repository,
            Supplier<List<AsyncJobHandler>> handlers,
            Clock clock,
            AsyncJobResultTransitionService transitionService,
            AsyncHookDispatcher hookDispatcher,
            AsyncJobMetrics metrics,
            Optional<AsyncJobWaitingCallbackPreparationCoordinator> waitingCallbackPreparationCoordinator
    ) {
        this(repository, handlers, clock, transitionService, hookDispatcher, metrics,
                waitingCallbackPreparationCoordinator, List::of);
    }

    public AsyncJobWorker(
            AsyncJobRepository repository,
            Supplier<List<AsyncJobHandler>> handlers,
            Clock clock,
            AsyncJobResultTransitionService transitionService,
            AsyncHookDispatcher hookDispatcher,
            AsyncJobMetrics metrics,
            Optional<AsyncJobWaitingCallbackPreparationCoordinator> waitingCallbackPreparationCoordinator,
            Supplier<List<AsyncJobExecutionStartContributor>> executionStartContributors
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.executionStartContributors = Objects.requireNonNull(executionStartContributors,
                "executionStartContributors must not be null");
        this.handlers = Objects.requireNonNull(handlers, "handlers must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.transitionService = Objects.requireNonNull(transitionService, "transitionService must not be null");
        this.hookDispatcher = Objects.requireNonNull(hookDispatcher, "hookDispatcher must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.waitingCallbackPreparationCoordinator = Objects.requireNonNull(
                waitingCallbackPreparationCoordinator,
                "waitingCallbackPreparationCoordinator must not be null"
        );
    }


    public boolean runNext() {
        Instant now = clock.instant();
        List<AsyncJob> claimed = repository.claimRunnable(now, 1);
        if (claimed.isEmpty()) {
            return false;
        }
        return executeClaimed(claimed.getFirst(), now);
    }

    public List<AsyncJob> findRunnable(int limit) {
        if (limit < 1) {
            return List.of();
        }
        return repository.findRunnable(clock.instant(), limit);
    }

    public List<AsyncJob> findRunnableAfter(AsyncJobRunnableCursor cursor, int limit) {
        if (limit < 1) {
            return List.of();
        }
        return repository.findRunnableAfter(clock.instant(), cursor, limit);
    }

    public Optional<AsyncJob> findById(Long jobId) {
        return repository.findById(Objects.requireNonNull(jobId, "jobId must not be null"));
    }

    public boolean runById(Long jobId) {
        Instant now = clock.instant();
        return repository.claimById(Objects.requireNonNull(jobId, "jobId must not be null"), now)
                .map(job -> executeClaimed(job, now))
                .orElse(false);
    }

    public int expireTimedOutWaitingJobs(int limit) {
        if (limit < 1) {
            return 0;
        }
        int expired = expireTimedOutWaitingInputJobs(limit);
        int remaining = limit - expired;
        if (remaining > 0) {
            expired += expireTimedOutWaitingCallbackJobs(remaining);
        }
        return expired;
    }

    public int expireTimedOutWaitingInputJobs(int limit) {
        if (limit < 1) {
            return 0;
        }
        Instant now = clock.instant();
        return dispatchClaimedExpiryOutcomes(
                repository.claimWaitingTimedOut(
                        AsyncJobStatus.WAITING_INPUT, "ASYNC_INPUT_TIMEOUT", now, limit
                )
        );
    }

    public int expireTimedOutWaitingCallbackJobs(int limit) {
        if (limit < 1) {
            return 0;
        }
        Instant now = clock.instant();
        return dispatchClaimedExpiryOutcomes(
                repository.claimWaitingTimedOut(
                        AsyncJobStatus.WAITING_CALLBACK, "ASYNC_CALLBACK_TIMEOUT", now, limit
                )
        );
    }

    public int expireTimedOutInteractiveJobs(int limit) {
        return expireTimedOutWaitingJobs(limit);
    }

    public int expireRunningJobs(int limit) {
        if (limit < 1) {
            return 0;
        }
        return dispatchClaimedExpiryOutcomes(repository.claimRunningTimedOut(clock.instant(), limit));
    }

    public int expireQueuedJobs(int limit) {
        if (limit < 1) {
            return 0;
        }
        return dispatchClaimedExpiryOutcomes(repository.claimQueuedTimedOut(clock.instant(), limit));
    }

    private int dispatchClaimedExpiryOutcomes(List<AsyncJob> jobs) {
        int expired = 0;
        for (AsyncJob job : jobs) {
            TraceContext.runWithTraceId(job.traceId(), () -> {
                if (job.status() == AsyncJobStatus.WAITING_RETRY) {
                    hookDispatcher.dispatchRetryScheduled(job);
                } else if (job.status() == AsyncJobStatus.CANCELLED) {
                    hookDispatcher.dispatchCancelled(job);
                } else {
                    hookDispatcher.dispatchFailed(job);
                }
            });
            expired += 1;
        }
        return expired;
    }

    private boolean executeClaimed(AsyncJob job, Instant now) {
        Instant startedAt = clock.instant();
        boolean[] executed = {false};
        TraceContext.runWithTraceId(job.traceId(),
                () -> executed[0] = AsyncJobExecutionResources.execute(job, () -> executeWithTrace(job,now)));
        if (executed[0]) {
            recordExecution(job, startedAt);
        }
        return executed[0];
    }

    private void recordExecution(AsyncJob job, Instant startedAt) {
        repository.findById(job.tenantId(), job.jobId()).ifPresent(current -> {
            Duration duration = Duration.between(startedAt, clock.instant());
            metrics.recordExecution(
                    current.jobType(),
                    current.status(),
                    duration
            );
            if (current.status() == AsyncJobStatus.WAITING_RETRY) {
                metrics.recordRetry(current.jobType());
            }
            logExecutionCompletion(current, duration);
        });
    }

    private boolean executeWithTrace(AsyncJob job, Instant now) {
        AsyncJob running = job;
        if (running.status() != AsyncJobStatus.RUNNING) {
            long expectedVersionNo = running.versionNo();
            running.markRunning(now);
            if (!repository.updateIfVersionMatches(running, expectedVersionNo)) {
                return false;
            }
        }
        log.info(
                "asyncJobStarted tenantId={} jobId={} jobType={} bizType={} bizId={} attempt={} traceId={}",
                running.tenantId(),
                running.jobId(),
                running.jobType(),
                running.bizType(),
                running.bizId(),
                running.attempts(),
                running.traceId()
        );
        int claimedAttempt = running.attempts();
        int initialStepCount = running.steps().size();

        AsyncJobResult result;
        try {
            for (AsyncJobExecutionStartContributor contributor : executionStartContributors.get()) {
                if (!contributor.prepare(running)) return false;
            }
            AsyncJobHandler handler = handlerMap(handlers.get()).get(running.jobType());
            if (handler == null) {
                log.warn(
                        "asyncJobHandlerMissing tenantId={} jobId={} jobType={} bizType={} bizId={} "
                                + "attempt={} traceId={}",
                        running.tenantId(),
                        running.jobId(),
                        running.jobType(),
                        running.bizType(),
                        running.bizId(),
                        running.attempts(),
                        running.traceId()
                );
                throw new IllegalStateException("No async job handler for type " + running.jobType());
            }
            if (!handler.supportsExecutionScope(running.executionScope())) {
                return applyHandlerResult(running, claimedAttempt, initialStepCount,
                        AsyncJobResult.permanentFailure("Async job handler does not support execution scope "
                                + running.executionScope()));
            }
            result = Objects.requireNonNull(
                    handler.handle(running),
                    "async job result must not be null"
            );
        } catch (Exception ex) {
            log.warn(
                    "asyncJobHandlerFailed tenantId={} jobId={} jobType={} bizType={} bizId={} "
                            + "attempt={} errorType={} traceId={}",
                    running.tenantId(),
                    running.jobId(),
                    running.jobType(),
                    running.bizType(),
                    running.bizId(),
                    running.attempts(),
                    ex.getClass().getName(),
                    running.traceId()
            );
            markFailedOrRetry(
                    running.tenantId(),
                    running.jobId(),
                    claimedAttempt,
                    handlerStepsAddedSince(running, initialStepCount),
                    initialStepCount,
                    ex.getMessage() == null || ex.getMessage().isBlank()
                            ? "ASYNC_JOB_HANDLER_FAILED:" + ex.getClass().getName()
                            : ex.getMessage(),
                    true
            );
            return true;
        }

        return applyHandlerResult(running, claimedAttempt, initialStepCount, result);
    }

    private void logExecutionCompletion(AsyncJob job, Duration duration) {
        if (job.status() == AsyncJobStatus.SUCCEEDED
                || job.status() == AsyncJobStatus.WAITING_INPUT
                || job.status() == AsyncJobStatus.WAITING_CALLBACK
                || job.status() == AsyncJobStatus.PENDING) {
            log.info(
                    "asyncJobCompleted tenantId={} jobId={} jobType={} bizType={} bizId={} status={} "
                            + "attempts={} durationMs={} traceId={}",
                    job.tenantId(),
                    job.jobId(),
                    job.jobType(),
                    job.bizType(),
                    job.bizId(),
                    job.status(),
                    job.attempts(),
                    duration.toMillis(),
                    job.traceId()
            );
            return;
        }
        log.warn(
                "asyncJobCompleted tenantId={} jobId={} jobType={} bizType={} bizId={} status={} "
                        + "attempts={} durationMs={} traceId={}",
                job.tenantId(),
                job.jobId(),
                job.jobType(),
                job.bizType(),
                job.bizId(),
                job.status(),
                job.attempts(),
                duration.toMillis(),
                job.traceId()
        );
    }

    private boolean applyHandlerResult(
            AsyncJob handlerJob,
            int claimedAttempt,
            int initialStepCount,
            AsyncJobResult result
    ) {
        List<AsyncJobStep> handlerSteps = handlerStepsAddedSince(handlerJob, initialStepCount);
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob current = repository.findById(handlerJob.tenantId(), handlerJob.jobId())
                    .orElseThrow(() -> new AsyncJobNotFoundException(handlerJob.jobId()));
            if (current.status() != AsyncJobStatus.RUNNING || current.attempts() != claimedAttempt) {
                return true;
            }
            long expectedVersionNo = current.versionNo();
            mergeHandlerSteps(current, handlerSteps, initialStepCount);
            if (current.cancellationRequestedAt() != null) {
                current.markCancelledAtSafePoint(clock.instant());
                if (repository.updateIfVersionMatches(current, expectedVersionNo)) {
                    dispatchCancelledHookAfterPersistence(current, claimedAttempt);
                    return true;
                }
                continue;
            }
            if (result.outcome() == AsyncJobResultOutcome.WAITING_CALLBACK
                    && result.preparation() != null) {
                prepareWaitingCallback(
                        handlerJob.tenantId(),
                        handlerJob.jobId(),
                        claimedAttempt,
                        result,
                        handlerSteps
                );
                return true;
            }
            try {
                transitionService.applyWithoutHookDispatch(current, result);
            } catch (Exception ex) {
                markFailedOrRetry(
                        handlerJob.tenantId(),
                        handlerJob.jobId(),
                        claimedAttempt,
                        handlerSteps,
                        initialStepCount,
                        ex.getMessage(),
                        true
                );
                return true;
            }
            if (repository.updateIfVersionMatches(current, expectedVersionNo)) {
                dispatchHooksAfterPersistence(current, result, claimedAttempt);
                return true;
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }

    private void markFailedOrRetry(
            Long tenantId,
            Long jobId,
            int claimedAttempt,
            List<AsyncJobStep> handlerSteps,
            int initialStepCount,
            String errorMessage,
            boolean retryable
    ) {
        AsyncJobResult failureResult = retryable
                ? AsyncJobResult.failure(errorMessage)
                : AsyncJobResult.permanentFailure(errorMessage);
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob current = repository.findById(tenantId, jobId)
                    .orElseThrow(() -> new AsyncJobNotFoundException(jobId));
            if (current.status() != AsyncJobStatus.RUNNING || current.attempts() != claimedAttempt) {
                return;
            }
            long expectedVersionNo = current.versionNo();
            mergeHandlerSteps(current, handlerSteps, initialStepCount);
            if (current.cancellationRequestedAt() != null) {
                current.markCancelledAtSafePoint(clock.instant());
                if (repository.updateIfVersionMatches(current, expectedVersionNo)) {
                    dispatchCancelledHookAfterPersistence(current, claimedAttempt);
                    return;
                }
                continue;
            }
            transitionService.applyWithoutHookDispatch(current, failureResult);
            if (repository.updateIfVersionMatches(current, expectedVersionNo)) {
                dispatchHooksAfterPersistence(current, failureResult, claimedAttempt);
                return;
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }

    private void prepareWaitingCallback(
            Long tenantId,
            Long jobId,
            int claimedAttempt,
            AsyncJobResult result,
            List<AsyncJobStep> handlerSteps
    ) {
        try {
            waitingCallbackPreparationCoordinator.orElseThrow(() -> new IllegalStateException(
                    "waiting callback preparation service is required for prepared callback result"
            )).prepare(tenantId, jobId, claimedAttempt, result, handlerSteps);
        } catch (Exception ex) {
            markFailedOrRetry(
                    tenantId,
                    jobId,
                    claimedAttempt,
                    handlerSteps,
                    0,
                    ex.getMessage(),
                    true
            );
        }
    }

    private void dispatchHooksAfterPersistence(AsyncJob job, AsyncJobResult result, int claimedAttempt) {
        try {
            transitionService.dispatchHooksAfterPersistence(job, result);
        } catch (Exception ex) {
            recoverFromHookFailure(job.tenantId(), job.jobId(), claimedAttempt, ex.getMessage());
        }
    }

    private void recoverFromHookFailure(Long tenantId, Long jobId, int claimedAttempt, String errorMessage) {
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob current = repository.findById(tenantId, jobId)
                    .orElseThrow(() -> new AsyncJobNotFoundException(jobId));
            if (current.attempts() != claimedAttempt) {
                return;
            }
            long expectedVersionNo = current.versionNo();
            if (current.cancellationRequestedAt() != null) {
                if (current.status() == AsyncJobStatus.RUNNING) {
                    current.markCancelledAtSafePoint(clock.instant());
                    if (repository.updateIfVersionMatches(current, expectedVersionNo)) {
                        dispatchCancelledHookAfterPersistence(current, claimedAttempt);
                        return;
                    }
                    continue;
                }
                return;
            }
            AsyncJobResult failedHookResult = AsyncJobResult.failure(errorMessage);
            transitionService.applyWithoutHookDispatch(current, failedHookResult);
            if (repository.updateIfVersionMatches(current, expectedVersionNo)) {
                try {
                    transitionService.dispatchHooksAfterPersistence(current, failedHookResult);
                } catch (Exception retryHookException) {
                    log.warn(
                            "asyncJobHookRecoveryFailed tenantId={} jobId={} jobType={} attempt={} errorType={} traceId={}",
                            current.tenantId(),
                            current.jobId(),
                            current.jobType(),
                            current.attempts(),
                            retryHookException.getClass().getName(),
                            current.traceId()
                    );
                }
                return;
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }

    private void dispatchCancelledHookAfterPersistence(AsyncJob job, int claimedAttempt) {
        try {
            transitionService.dispatchCancelledAfterPersistence(job);
        } catch (Exception ex) {
            log.warn(
                    "asyncJobCancelledHookFailed tenantId={} jobId={} jobType={} attempt={} errorType={} traceId={}",
                    job.tenantId(),
                    job.jobId(),
                    job.jobType(),
                    claimedAttempt,
                    ex.getClass().getName(),
                    job.traceId()
            );
        }
    }

    private static List<AsyncJobStep> handlerStepsAddedSince(AsyncJob job, int initialStepCount) {
        return List.copyOf(
                job.steps().subList(initialStepCount, job.steps().size())
        );
    }

    private static void mergeHandlerSteps(
            AsyncJob current,
            List<AsyncJobStep> handlerSteps,
            int initialStepCount
    ) {
        int expectedIndex = initialStepCount;
        for (AsyncJobStep handlerStep : handlerSteps) {
            if (current.steps().size() > expectedIndex
                    && current.steps().get(expectedIndex).equals(handlerStep)) {
                expectedIndex += 1;
                continue;
            }
            if (current.steps().stream().noneMatch(step -> step.stepName().equals(handlerStep.stepName()))) {
                current.addStep(handlerStep);
            }
            expectedIndex += 1;
        }
    }

    private static Map<String, AsyncJobHandler> handlerMap(List<AsyncJobHandler> handlers) {
        return Objects.requireNonNull(handlers, "handlers must not be null")
                .stream()
                .collect(Collectors.toUnmodifiableMap(AsyncJobHandler::jobType, Function.identity()));
    }
}
