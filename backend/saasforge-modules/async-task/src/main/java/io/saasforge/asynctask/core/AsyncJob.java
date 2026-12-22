package io.saasforge.asynctask.core;

import io.saasforge.security.ExecutionScope;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class AsyncJob {

    private final Long tenantId;
    private final Long sourceAppId;
    private final ExecutionScope executionScope;
    private final Long jobId;
    private final AsyncJobRequester requestedBy;
    private final String jobType;
    private final String bizType;
    private final String bizId;
    private final Map<String, Object> payload;
    private final int maxAttempts;
    private final String idempotencyKey;
    private final AsyncJobTriggerMode triggerMode;
    private final String triggerReference;
    private final int priority;
    private Instant timeoutAt;
    private final String traceId;
    private final Instant createdAt;
    private final List<AsyncJobStep> steps = new ArrayList<>();
    private AsyncJobStatus status;
    private int attempts;
    private boolean retryOnTimeout;
    private int retryBaselineAttempt;
    private int queuedTimeoutCount;
    private int progressPercent;
    private String progressDescription = "";
    private Map<String, Object> resultPayload = Map.of();
    private String lastError;
    private Instant nextRunAt;
    private Instant startedAt;
    private Instant finishedAt;
    private Instant cancellationRequestedAt;
    private Instant updatedAt;
    private long versionNo;

    private AsyncJob(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            AsyncJobRequester requestedBy,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            int priority,
            Instant timeoutAt,
            String traceId,
            Instant createdAt,
            ExecutionScope executionScope
    ,
            String triggerReference) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("priority must not be negative");
        }
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.executionScope = Objects.requireNonNull(executionScope, "executionScope must not be null");
        executionScope.validate(tenantId, sourceAppId);
        this.sourceAppId = sourceAppId;
        this.jobId = Objects.requireNonNull(jobId, "jobId must not be null");
        this.requestedBy = Objects.requireNonNull(requestedBy, "requestedBy must not be null");
        this.jobType = Objects.requireNonNull(jobType, "jobType must not be null");
        this.bizType = Objects.requireNonNull(bizType, "bizType must not be null");
        this.bizId = Objects.requireNonNull(bizId, "bizId must not be null");
        this.payload = Map.copyOf(Objects.requireNonNull(payload, "payload must not be null"));
        this.maxAttempts = maxAttempts;
        this.idempotencyKey = idempotencyKey;
        this.triggerMode = triggerMode == null ? AsyncJobTriggerMode.SCHEDULED : triggerMode;
        this.triggerReference = SubmitAsyncJobCommand.validateTriggerReference(this.triggerMode,triggerReference);
        this.priority = priority;
        this.timeoutAt = timeoutAt;
        this.traceId = traceId;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = createdAt;
        this.nextRunAt = createdAt;
        this.status = AsyncJobStatus.PENDING;
    }

    public static AsyncJob rehydrate(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            AsyncJobRequester requestedBy,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            int priority,
            Instant timeoutAt,
            String traceId,
            Instant createdAt,
            List<AsyncJobStep> steps,
            AsyncJobStatus status,
            int attempts,
            int progressPercent,
            String progressDescription,
            Map<String, Object> resultPayload,
            String lastError,
            Instant nextRunAt,
            Instant startedAt,
            Instant finishedAt,
            Instant updatedAt,
            long versionNo
    ) {
        return rehydrate(
                tenantId,
                sourceAppId,
                jobId,
                requestedBy,
                jobType,
                bizType,
                bizId,
                payload,
                maxAttempts,
                idempotencyKey,
                triggerMode,
                priority,
                timeoutAt,
                traceId,
                createdAt,
                steps,
                status,
                attempts,
                progressPercent,
                progressDescription,
                resultPayload,
                lastError,
                nextRunAt,
                startedAt,
                finishedAt,
                updatedAt,
                versionNo,
                null
        );
    }

    public static AsyncJob rehydrate(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            AsyncJobRequester requestedBy,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            int priority,
            Instant timeoutAt,
            String traceId,
            Instant createdAt,
            List<AsyncJobStep> steps,
            AsyncJobStatus status,
            int attempts,
            int progressPercent,
            String progressDescription,
            Map<String, Object> resultPayload,
            String lastError,
            Instant nextRunAt,
            Instant startedAt,
            Instant finishedAt,
            Instant updatedAt,
            long versionNo,
            Instant cancellationRequestedAt
    ) {
        return rehydrate(tenantId, sourceAppId, jobId, requestedBy, jobType, bizType, bizId, payload,
                maxAttempts, idempotencyKey, triggerMode, priority, timeoutAt, traceId, createdAt, steps,
                status, attempts, progressPercent, progressDescription, resultPayload, lastError, nextRunAt,
                startedAt, finishedAt, updatedAt, versionNo, cancellationRequestedAt, false, 0, 0);
    }

    public static AsyncJob rehydrate(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            AsyncJobRequester requestedBy,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            int priority,
            Instant timeoutAt,
            String traceId,
            Instant createdAt,
            List<AsyncJobStep> steps,
            AsyncJobStatus status,
            int attempts,
            int progressPercent,
            String progressDescription,
            Map<String, Object> resultPayload,
            String lastError,
            Instant nextRunAt,
            Instant startedAt,
            Instant finishedAt,
            Instant updatedAt,
            long versionNo,
            Instant cancellationRequestedAt,
            boolean retryOnTimeout,
            int retryBaselineAttempt,
            int queuedTimeoutCount
    ) {
        return rehydrate(tenantId, sourceAppId, jobId, requestedBy, jobType, bizType, bizId, payload,
                maxAttempts, idempotencyKey, triggerMode, priority, timeoutAt, traceId, createdAt, steps,
                status, attempts, progressPercent, progressDescription, resultPayload, lastError, nextRunAt,
                startedAt, finishedAt, updatedAt, versionNo, cancellationRequestedAt, retryOnTimeout,
                retryBaselineAttempt, queuedTimeoutCount, ExecutionScope.APP);
    }

    public static AsyncJob rehydrate(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            AsyncJobRequester requestedBy,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            int priority,
            Instant timeoutAt,
            String traceId,
            Instant createdAt,
            List<AsyncJobStep> steps,
            AsyncJobStatus status,
            int attempts,
            int progressPercent,
            String progressDescription,
            Map<String, Object> resultPayload,
            String lastError,
            Instant nextRunAt,
            Instant startedAt,
            Instant finishedAt,
            Instant updatedAt,
            long versionNo,
            Instant cancellationRequestedAt,
            boolean retryOnTimeout,
            int retryBaselineAttempt,
            int queuedTimeoutCount,
            ExecutionScope executionScope
    ) {
        return rehydrate(tenantId, sourceAppId, jobId, requestedBy, jobType, bizType, bizId, payload, maxAttempts, idempotencyKey, triggerMode, priority, timeoutAt, traceId, createdAt, steps, status, attempts, progressPercent, progressDescription, resultPayload, lastError, nextRunAt, startedAt, finishedAt, updatedAt, versionNo, cancellationRequestedAt, retryOnTimeout, retryBaselineAttempt, queuedTimeoutCount, executionScope, null);
    }

    public static AsyncJob rehydrate(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            AsyncJobRequester requestedBy,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            int priority,
            Instant timeoutAt,
            String traceId,
            Instant createdAt,
            List<AsyncJobStep> steps,
            AsyncJobStatus status,
            int attempts,
            int progressPercent,
            String progressDescription,
            Map<String, Object> resultPayload,
            String lastError,
            Instant nextRunAt,
            Instant startedAt,
            Instant finishedAt,
            Instant updatedAt,
            long versionNo,
            Instant cancellationRequestedAt,
            boolean retryOnTimeout,
            int retryBaselineAttempt,
            int queuedTimeoutCount,
            ExecutionScope executionScope
    ,
            String triggerReference) {
        if (attempts < 0) {
            throw new IllegalArgumentException("attempts must not be negative");
        }
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        validateProgressPercent(progressPercent);
        AsyncJob job = new AsyncJob(
                tenantId,
                sourceAppId,
                jobId,
                requestedBy,
                jobType,
                bizType,
                bizId,
                payload,
                maxAttempts,
                idempotencyKey,
                triggerMode,
                priority,
                timeoutAt,
                traceId,
                createdAt,
                executionScope
        ,
                triggerReference);
        job.steps.addAll(List.copyOf(Objects.requireNonNull(steps, "steps must not be null")));
        job.status = Objects.requireNonNull(status, "status must not be null");
        job.attempts = attempts;
        job.progressPercent = progressPercent;
        job.progressDescription = Objects.requireNonNull(progressDescription, "progressDescription must not be null");
        job.resultPayload = Map.copyOf(Objects.requireNonNull(resultPayload, "resultPayload must not be null"));
        job.lastError = lastError;
        job.nextRunAt = Objects.requireNonNull(nextRunAt, "nextRunAt must not be null");
        job.startedAt = startedAt;
        job.finishedAt = finishedAt;
        job.cancellationRequestedAt = cancellationRequestedAt;
        job.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        job.versionNo = versionNo;
        if (retryBaselineAttempt < 0 || retryBaselineAttempt > attempts || queuedTimeoutCount < 0) {
            throw new IllegalArgumentException("invalid retry budget counters");
        }
        if (retryOnTimeout && (timeoutAt == null || !timeoutAt.isAfter(nextRunAt))) {
            throw new IllegalArgumentException("retryOnTimeout requires a positive timeout window");
        }
        job.retryOnTimeout = retryOnTimeout;
        job.retryBaselineAttempt = retryBaselineAttempt;
        job.queuedTimeoutCount = queuedTimeoutCount;
        return job;
    }

    public static AsyncJob create(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            Instant createdAt
    ) {
        return create(
                tenantId,
                sourceAppId,
                jobId,
                jobType,
                bizType,
                bizId,
                payload,
                maxAttempts,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                null,
                null,
                createdAt
        );
    }

    public static AsyncJob create(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            int priority,
            Duration timeout,
            String traceId,
            Instant createdAt
    ) {
        return create(
                tenantId,
                sourceAppId,
                jobId,
                AsyncJobRequester.system(),
                jobType,
                bizType,
                bizId,
                payload,
                maxAttempts,
                idempotencyKey,
                triggerMode,
                priority,
                timeout,
                traceId,
                createdAt
        );
    }

    public static AsyncJob create(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            AsyncJobRequester requestedBy,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            int priority,
            Duration timeout,
            String traceId,
            Instant createdAt
    ) {
        return create(tenantId, sourceAppId, jobId, requestedBy, jobType, bizType, bizId, payload,
                maxAttempts, idempotencyKey, triggerMode, priority, timeout, traceId, createdAt, ExecutionScope.APP);
    }

    public static AsyncJob create(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            AsyncJobRequester requestedBy,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts,
            String idempotencyKey,
            AsyncJobTriggerMode triggerMode,
            int priority,
            Duration timeout,
            String traceId,
            Instant createdAt,
            ExecutionScope executionScope
    ) {
        Instant timeoutAt = timeout == null ? null : createdAt.plus(timeout);
        return new AsyncJob(
                tenantId,
                sourceAppId,
                jobId,
                requestedBy,
                jobType,
                bizType,
                bizId,
                payload,
                maxAttempts,
                idempotencyKey,
                triggerMode,
                priority,
                timeoutAt,
                traceId,
                createdAt,
                executionScope
        ,
                null);
    }

    public static AsyncJob create(
            SubmitAsyncJobCommand command,
            Long jobId,
            AsyncJobRequester requestedBy,
            String traceId,
            Instant createdAt
    ) {
        Objects.requireNonNull(command, "command must not be null");
        AsyncJob job = new AsyncJob(command.tenantId(),command.sourceAppId(),jobId,requestedBy,command.jobType(),command.bizType(),command.bizId(),
                command.payload(),command.maxAttempts(),command.idempotencyKey(),command.triggerMode(),command.priority(),
                command.timeout()==null?null:createdAt.plus(command.timeout()),traceId,createdAt,command.executionScope(),command.triggerReference());
        job.retryOnTimeout = command.retryOnTimeout();
        job.rescheduleAt(command.nextRunAt() == null || command.nextRunAt().isBefore(createdAt)
                ? createdAt : command.nextRunAt());
        return job;
    }

    public static AsyncJob createWaitingInput(
            SubmitAsyncJobCommand command,
            Long jobId,
            AsyncJobRequester requestedBy,
            String description,
            String traceId,
            Instant createdAt
    ) {
        AsyncJob job = create(command, jobId, requestedBy, traceId, createdAt);
        job.status = AsyncJobStatus.WAITING_INPUT;
        job.progressDescription = requireText(description);
        return job;
    }

    public Long tenantId() {
        return tenantId;
    }

    public Long sourceAppId() {
        return sourceAppId;
    }

    public ExecutionScope executionScope() {
        return executionScope;
    }

    public Long jobId() {
        return jobId;
    }

    public AsyncJobRequester requestedBy() {
        return requestedBy;
    }

    public String jobType() {
        return jobType;
    }

    public String bizType() {
        return bizType;
    }

    public String bizId() {
        return bizId;
    }

    public Map<String, Object> payload() {
        return payload;
    }

    public boolean retryOnTimeout() { return retryOnTimeout; }

    public int retryBaselineAttempt() { return retryBaselineAttempt; }

    public int queuedTimeoutCount() { return queuedTimeoutCount; }

    public boolean hasRetryBudget() {
        return (long) attempts - retryBaselineAttempt + queuedTimeoutCount < maxAttempts;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public String triggerReference() { return triggerReference; }

    public AsyncJobTriggerMode triggerMode() {
        return triggerMode;
    }

    public int priority() {
        return priority;
    }

    public Instant timeoutAt() {
        return timeoutAt;
    }

    public String traceId() {
        return traceId;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public AsyncJobStatus status() {
        return status;
    }

    public int attempts() {
        return attempts;
    }

    /** Executed retries in the current round, excluding successful continuations and the first try. */
    public int retryAttempts() {
        return Math.max(0, attempts - retryBaselineAttempt - 1);
    }

    public int progressPercent() {
        return progressPercent;
    }

    public String progressDescription() {
        return progressDescription;
    }

    public Map<String, Object> resultPayload() {
        return resultPayload;
    }

    public String lastError() {
        return lastError;
    }

    public Instant nextRunAt() {
        return nextRunAt;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    public Instant cancellationRequestedAt() {
        return cancellationRequestedAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long versionNo() {
        return versionNo;
    }

    public List<AsyncJobStep> steps() {
        return Collections.unmodifiableList(steps);
    }

    public boolean runnableAt(Instant now) {
        Instant checkedAt = Objects.requireNonNull(now, "now must not be null");
        return (status == AsyncJobStatus.PENDING || status == AsyncJobStatus.WAITING_RETRY)
                && !nextRunAt.isAfter(checkedAt)
                && (timeoutAt == null || timeoutAt.isAfter(checkedAt));
    }

    public void markRunning(Instant now) {
        status = AsyncJobStatus.RUNNING;
        attempts += 1;
        if (startedAt == null) {
            startedAt = now;
        }
        updatedAt = now;
        versionNo += 1;
    }

    void markSucceeded(Map<String, Object> resultPayload, Instant now) {
        status = AsyncJobStatus.SUCCEEDED;
        progressPercent = 100;
        this.resultPayload = Map.copyOf(resultPayload);
        lastError = null;
        finishedAt = now;
        updatedAt = now;
        versionNo += 1;
    }

    void markWaitingRetry(String errorMessage, Instant nextRunAt, Instant now) {
        status = AsyncJobStatus.WAITING_RETRY;
        lastError = errorMessage;
        rescheduleAt(nextRunAt);
        updatedAt = now;
        versionNo += 1;
    }

    boolean requeueInterruptedExecution(Instant now, Instant businessDeadline) {
        if (status != AsyncJobStatus.RUNNING) return false;
        if (cancellationRequestedAt != null) {
            markCancelledAtSafePoint(now);
            return true;
        }
        timeoutAt = timeoutAt == null ? businessDeadline : timeoutAt;
        if (timeoutAt == null || !now.isBefore(timeoutAt)) {
            status = AsyncJobStatus.TIMEOUT;
            lastError = "ASYNC_INTERRUPTED_EXECUTION_TIMEOUT";
            finishedAt = now;
        } else if (!hasRetryBudget()) {
            markFailed("ASYNC_INTERRUPTED_RETRY_BUDGET_EXHAUSTED",now);
            return true;
        } else {
            status = AsyncJobStatus.WAITING_RETRY;
            nextRunAt = now;
            lastError = "ASYNC_INTERRUPTED_EXECUTION";
        }
        updatedAt = now;
        versionNo += 1;
        return true;
    }

    void markWaitingInput(String description, Map<String, Object> resultPayload, Instant now) {
        status = AsyncJobStatus.WAITING_INPUT;
        progressDescription = Objects.requireNonNull(description, "description must not be null");
        this.resultPayload = Map.copyOf(Objects.requireNonNull(resultPayload, "resultPayload must not be null"));
        lastError = null;
        updatedAt = Objects.requireNonNull(now, "now must not be null");
        versionNo += 1;
    }

    void markWaitingCallback(String description, Map<String, Object> resultPayload, Instant now) {
        if (status != AsyncJobStatus.RUNNING) {
            throw new IllegalStateException("only a running async job can wait for callback");
        }
        status = AsyncJobStatus.WAITING_CALLBACK;
        progressDescription = Objects.requireNonNull(description, "description must not be null");
        this.resultPayload = Map.copyOf(Objects.requireNonNull(resultPayload, "resultPayload must not be null"));
        lastError = null;
        updatedAt = Objects.requireNonNull(now, "now must not be null");
        versionNo += 1;
    }

    void markPendingFromInput(Instant now) {
        if (status != AsyncJobStatus.WAITING_INPUT) {
            throw new IllegalStateException("async job is not waiting for input");
        }
        status = AsyncJobStatus.PENDING;
        nextRunAt = Objects.requireNonNull(now, "now must not be null");
        retryBaselineAttempt = attempts;
        queuedTimeoutCount = 0;
        updatedAt = now;
        versionNo += 1;
    }

    void retry(Instant now) {
        if (!status.canRetry()) {
            throw new IllegalStateException("only failed or timed-out job can be retried");
        }
        status = AsyncJobStatus.PENDING;
        rescheduleAt(now);
        finishedAt = null;
        lastError = null;
        progressPercent = 0;
        progressDescription = "retry scheduled";
        updatedAt = now;
        versionNo += 1;
    }

    void rescheduleExecution(Instant scheduledAt, Map<String, Object> resultPayload, Instant now, boolean preserveRetryBudget) {
        if (status != AsyncJobStatus.RUNNING || cancellationRequestedAt != null) {
            throw new IllegalStateException("only an uncancelled running async job can reschedule");
        }
        Objects.requireNonNull(scheduledAt, "scheduledAt must not be null");
        Objects.requireNonNull(now, "now must not be null");
        this.resultPayload = Map.copyOf(Objects.requireNonNull(resultPayload, "resultPayload must not be null"));
        Instant due = scheduledAt.isBefore(now) ? now : scheduledAt;
        if (preserveRetryBudget) {
            nextRunAt = due;
            retryBaselineAttempt += 1;
        } else {
            rescheduleAt(due);
            retryBaselineAttempt = attempts;
            queuedTimeoutCount = 0;
        }
        status = AsyncJobStatus.PENDING;
        lastError = null;
        finishedAt = null;
        updatedAt = now;
        versionNo += 1;
    }

    private void rescheduleAt(Instant scheduledAt) {
        Instant requiredScheduledAt = Objects.requireNonNull(scheduledAt, "scheduledAt must not be null");
        Duration timeoutWindow = timeoutAt == null ? null : Duration.between(nextRunAt, timeoutAt);
        nextRunAt = requiredScheduledAt;
        if (timeoutWindow != null) {
            timeoutAt = requiredScheduledAt.plus(timeoutWindow);
        }
    }

    void cancel(Instant now) {
        requestCancellation(now);
    }

    public void requestCancellation(Instant now) {
        Instant requestedAt = Objects.requireNonNull(now, "now must not be null");
        if (status == AsyncJobStatus.CANCELLED) {
            return;
        }
        if (status == AsyncJobStatus.RUNNING) {
            if (cancellationRequestedAt == null) {
                cancellationRequestedAt = requestedAt;
                updatedAt = requestedAt;
                versionNo += 1;
            }
            return;
        }
        if (!status.canCancel()) {
            throw new IllegalStateException("only active async job can be cancelled");
        }
        cancellationRequestedAt = requestedAt;
        status = AsyncJobStatus.CANCELLED;
        finishedAt = requestedAt;
        updatedAt = requestedAt;
        versionNo += 1;
    }

    public void markCancelledAtSafePoint(Instant now) {
        Instant cancelledAt = Objects.requireNonNull(now, "now must not be null");
        if (status == AsyncJobStatus.CANCELLED) {
            return;
        }
        if (status != AsyncJobStatus.RUNNING) {
            throw new IllegalStateException("only a running async job can be cancelled at a safe point");
        }
        if (cancellationRequestedAt == null) {
            throw new IllegalStateException("async job cancellation was not requested");
        }
        status = AsyncJobStatus.CANCELLED;
        finishedAt = cancelledAt;
        updatedAt = cancelledAt;
        versionNo += 1;
    }

    public void continueFromCallback(Instant now) {
        if (status != AsyncJobStatus.WAITING_CALLBACK) {
            throw new IllegalStateException("async job is not waiting for callback");
        }
        status = AsyncJobStatus.PENDING;
        nextRunAt = Objects.requireNonNull(now, "now must not be null");
        updatedAt = now;
        versionNo += 1;
    }

    void markFailed(String errorMessage, Instant now) {
        markFailed(errorMessage, Map.of(), now);
    }

    void markFailed(String errorMessage, Map<String, Object> resultPayload, Instant now) {
        status = AsyncJobStatus.FAILED;
        lastError = errorMessage;
        this.resultPayload = Map.copyOf(Objects.requireNonNull(resultPayload, "resultPayload must not be null"));
        finishedAt = now;
        updatedAt = now;
        versionNo += 1;
    }

    public void markTimedOut(String errorMessage, Instant now) {
        if (status != AsyncJobStatus.WAITING_INPUT && status != AsyncJobStatus.WAITING_CALLBACK) {
            throw new IllegalStateException("only a waiting async job can time out");
        }
        status = AsyncJobStatus.TIMEOUT;
        lastError = Objects.requireNonNull(errorMessage, "errorMessage must not be null");
        finishedAt = Objects.requireNonNull(now, "now must not be null");
        updatedAt = now;
        versionNo += 1;
    }

    public void markQueuedTimedOut(String errorMessage, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if ((status != AsyncJobStatus.PENDING && status != AsyncJobStatus.WAITING_RETRY)
                || timeoutAt == null || timeoutAt.isAfter(now)) {
            throw new IllegalStateException("only an expired queued async job can time out");
        }
        if (cancellationRequestedAt != null) {
            status = AsyncJobStatus.CANCELLED;
        } else {
            if (retryOnTimeout) {
                queuedTimeoutCount += 1;
            }
            if (retryOnTimeout && hasRetryBudget()) {
                markWaitingRetry(errorMessage, now, now);
                finishedAt = null;
                return;
            }
            status = AsyncJobStatus.TIMEOUT;
        }
        lastError = Objects.requireNonNull(errorMessage, "errorMessage must not be null");
        finishedAt = now;
        updatedAt = now;
        versionNo += 1;
    }

    public void markRunningTimedOut(String errorMessage, Instant now) {
        if (status != AsyncJobStatus.RUNNING) {
            throw new IllegalStateException("only a running async job can time out");
        }
        if (cancellationRequestedAt != null) {
            status = AsyncJobStatus.CANCELLED;
        } else {
            if (retryOnTimeout && hasRetryBudget()) {
                markWaitingRetry(errorMessage, now, now);
                finishedAt = null;
                return;
            }
            status = AsyncJobStatus.TIMEOUT;
        }
        lastError = Objects.requireNonNull(errorMessage, "errorMessage must not be null");
        finishedAt = Objects.requireNonNull(now, "now must not be null");
        updatedAt = now;
        versionNo += 1;
    }

    void addStep(AsyncJobStep step) {
        steps.add(step);
        versionNo += 1;
    }

    void updateStepResult(
            String stepName,
            AsyncJobStepStatus status,
            Map<String, Object> resultPayload,
            String errorMessage,
            Instant now
    ) {
        AsyncJobStep step = new AsyncJobStep(
                requireStepName(stepName),
                Objects.requireNonNull(status, "status must not be null"),
                Objects.requireNonNull(resultPayload, "resultPayload must not be null"),
                errorMessage
        );
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).stepName().equals(step.stepName())) {
                steps.set(i, step);
                updatedAt = Objects.requireNonNull(now, "now must not be null");
                versionNo += 1;
                return;
            }
        }
        steps.add(step);
        updatedAt = Objects.requireNonNull(now, "now must not be null");
        versionNo += 1;
    }

    void updateProgress(int progressPercent, String progressDescription, Instant now) {
        validateProgressPercent(progressPercent);
        if (progressPercent < this.progressPercent) {
            throw new IllegalArgumentException("progressPercent must not move backward within one attempt");
        }
        this.progressPercent = progressPercent;
        this.progressDescription = Objects.requireNonNull(progressDescription, "progressDescription must not be null");
        updatedAt = Objects.requireNonNull(now, "now must not be null");
        versionNo += 1;
    }

    void updateResultPayload(Map<String, Object> resultPayload, Instant now) {
        this.resultPayload = Map.copyOf(Objects.requireNonNull(resultPayload, "resultPayload must not be null"));
        updatedAt = Objects.requireNonNull(now, "now must not be null");
        versionNo += 1;
    }

    private static void validateProgressPercent(int progressPercent) {
        if (progressPercent < 0 || progressPercent > 100) {
            throw new IllegalArgumentException("progressPercent must be between 0 and 100");
        }
    }

    private static String requireStepName(String stepName) {
        if (stepName == null || stepName.isBlank()) {
            throw new IllegalArgumentException("stepName must not be blank");
        }
        return stepName;
    }

    private static String requireText(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("description must not be blank");
        }
        return value;
    }
}
