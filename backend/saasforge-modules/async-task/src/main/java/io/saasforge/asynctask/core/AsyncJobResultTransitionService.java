package io.saasforge.asynctask.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AsyncJobResultTransitionService {

    private static final Logger log = LoggerFactory.getLogger(AsyncJobResultTransitionService.class);

    private final Clock clock;
    private final Duration retryDelay;
    private final AsyncHookDispatcher hookDispatcher;

    public AsyncJobResultTransitionService(
            Clock clock,
            Duration retryDelay,
            AsyncHookDispatcher hookDispatcher
    ) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.retryDelay = Objects.requireNonNull(retryDelay, "retryDelay must not be null");
        this.hookDispatcher = Objects.requireNonNull(hookDispatcher, "hookDispatcher must not be null");
    }

    public void apply(AsyncJob job, AsyncJobResult result) {
        apply(job, result, true);
    }

    void applyWithoutHookDispatch(AsyncJob job, AsyncJobResult result) {
        apply(job, result, false);
    }

    void dispatchHooksAfterPersistence(AsyncJob job, AsyncJobResult result) {
        switch (result.outcome()) {
            case SUCCEEDED -> hookDispatcher.dispatchSucceeded(job);
            case WAITING_INPUT -> hookDispatcher.dispatchWaitingInput(job);
            case FAILED -> {
                if (job.status() == AsyncJobStatus.WAITING_RETRY) {
                    hookDispatcher.dispatchRetryScheduled(job);
                } else if (job.status() == AsyncJobStatus.FAILED) {
                    hookDispatcher.dispatchFailed(job);
                }
            }
            case CANCELLED -> hookDispatcher.dispatchCancelled(job);
            case RESCHEDULE -> hookDispatcher.dispatchRescheduled(job);
            case WAITING_CALLBACK, CONTINUE -> {
            }
        }
    }

    public void dispatchCancelledAfterPersistence(AsyncJob job) {
        hookDispatcher.dispatchCancelled(Objects.requireNonNull(job, "job must not be null"));
    }

    public void dispatchFailedAfterPersistence(AsyncJob job) {
        hookDispatcher.dispatchFailed(Objects.requireNonNull(job, "job must not be null"));
    }

    private void apply(AsyncJob job, AsyncJobResult result, boolean dispatchHooks) {
        Objects.requireNonNull(job, "job must not be null");
        Objects.requireNonNull(result, "result must not be null");

        switch (result.outcome()) {
            case SUCCEEDED -> {
                job.markSucceeded(result.resultPayload(), clock.instant());
                if (dispatchHooks) {
                    hookDispatcher.dispatchSucceeded(job);
                }
                log.info(
                        "asyncJobResultApplied tenantId={} sourceAppId={} jobId={} jobType={} outcome={} status={} traceId={}",
                        job.tenantId(),
                        job.sourceAppId(),
                        job.jobId(),
                        job.jobType(),
                        result.outcome(),
                        job.status(),
                        job.traceId()
                );
            }
            case WAITING_INPUT -> {
                job.markWaitingInput(
                        result.errorMessage(),
                        result.resultPayload(),
                        clock.instant()
                );
                log.info(
                        "asyncJobResultApplied tenantId={} sourceAppId={} jobId={} jobType={} outcome={} status={} traceId={}",
                        job.tenantId(),
                        job.sourceAppId(),
                        job.jobId(),
                        job.jobType(),
                        result.outcome(),
                        job.status(),
                        job.traceId()
                );
            }
            case WAITING_CALLBACK -> {
                job.markWaitingCallback(
                        result.errorMessage(),
                        result.resultPayload(),
                        clock.instant()
                );
                log.info(
                        "asyncJobResultApplied tenantId={} sourceAppId={} jobId={} jobType={} outcome={} status={} traceId={}",
                        job.tenantId(),
                        job.sourceAppId(),
                        job.jobId(),
                        job.jobType(),
                        result.outcome(),
                        job.status(),
                        job.traceId()
                );
            }
            case RESCHEDULE -> {
                job.rescheduleExecution(result.nextRunAt(), result.resultPayload(), clock.instant(), result.preserveRetryBudget());
                if (dispatchHooks) hookDispatcher.dispatchRescheduled(job);
            }
            case CONTINUE -> {
                job.continueFromCallback(clock.instant());
                log.info(
                        "asyncJobResultApplied tenantId={} sourceAppId={} jobId={} jobType={} outcome={} status={} traceId={}",
                        job.tenantId(),
                        job.sourceAppId(),
                        job.jobId(),
                        job.jobType(),
                        result.outcome(),
                        job.status(),
                        job.traceId()
                );
            }
            case CANCELLED -> {
                if (job.status() != AsyncJobStatus.RUNNING) {
                    throw new IllegalStateException("only a running async job can apply a cancelled result");
                }
                Instant now = clock.instant();
                job.requestCancellation(now);
                job.markCancelledAtSafePoint(now);
                if (dispatchHooks) {
                    hookDispatcher.dispatchCancelled(job);
                }
                log.info(
                        "asyncJobResultApplied tenantId={} sourceAppId={} jobId={} jobType={} outcome={} status={} traceId={}",
                        job.tenantId(),
                        job.sourceAppId(),
                        job.jobId(),
                        job.jobType(),
                        result.outcome(),
                        job.status(),
                        job.traceId()
                );
            }
            case FAILED -> markFailedOrRetry(
                    job,
                    result.errorMessage(),
                    result.resultPayload(),
                    result.retryable(),
                    result.nextRunAt(),
                    dispatchHooks
            );
        }
    }

    private void markFailedOrRetry(
            AsyncJob job,
            String errorMessage,
            Map<String, Object> resultPayload,
            boolean retryable,
            Instant retryAt,
            boolean dispatchHooks
    ) {
        Instant now = clock.instant();
        if (retryable && job.hasRetryBudget()) {
            Instant defaultRetryAt = now.plus(retryDelay);
            Instant requestedRetryAt = retryAt == null || retryAt.isBefore(defaultRetryAt)
                    ? defaultRetryAt
                    : retryAt;
            job.markWaitingRetry(errorMessage, requestedRetryAt, now);
            if (dispatchHooks) {
                hookDispatcher.dispatchRetryScheduled(job);
            }
            log.warn(
                    "asyncJobResultApplied tenantId={} sourceAppId={} jobId={} jobType={} outcome={} status={} "
                            + "retryAt={} errorMessage={} traceId={}",
                    job.tenantId(),
                    job.sourceAppId(),
                    job.jobId(),
                    job.jobType(),
                    AsyncJobResultOutcome.FAILED,
                    job.status(),
                    job.nextRunAt(),
                    errorMessage,
                    job.traceId()
            );
        } else {
            job.markFailed(errorMessage, resultPayload, now);
            if (dispatchHooks) {
                hookDispatcher.dispatchFailed(job);
            }
            log.warn(
                    "asyncJobResultApplied tenantId={} sourceAppId={} jobId={} jobType={} outcome={} status={} "
                            + "errorMessage={} traceId={}",
                    job.tenantId(),
                    job.sourceAppId(),
                    job.jobId(),
                    job.jobType(),
                    AsyncJobResultOutcome.FAILED,
                    job.status(),
                    errorMessage,
                    job.traceId()
            );
        }
    }
}
