package io.saasforge.retention.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.retention.application.RetentionJobExecution;
import io.saasforge.retention.application.RetentionScanProgressStore;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionTargetSummary;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.TenantIds;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Writes checkpoints through the async-job application service in the caller's cleanup transaction. */
public final class AsyncJobRetentionScanProgressStore implements RetentionScanProgressStore {
    private static final String PREFIX = "retention-scan-";
    private final AsyncJobRepository jobs;
    private final AsyncJobProgressService progress;
    private final Clock clock;

    public AsyncJobRetentionScanProgressStore(AsyncJobRepository jobs, AsyncJobProgressService progress, Clock clock) {
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
        this.progress = Objects.requireNonNull(progress, "progress must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }
    public RetentionJobExecution execution(ExecutionScope scope, Long appId, Long jobId) {
        AsyncJob job = find(scope, TenantIds.DEFAULT_PLATFORM_TENANT_ID, appId, jobId, false);
        validateJob(job, scope, appId);
        return new RetentionJobExecution(scope, job.tenantId(), appId, jobId, job.attempts(), job.createdAt(), job.timeoutAt(), job.startedAt());
    }
    public LockedJob lockExecution(RetentionJobExecution execution) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("cleanup checkpoint requires an active database transaction");
        }
        AsyncJob job = find(execution.executionScope(), execution.tenantId(), execution.sourceAppId(), execution.jobId(), true);
        validateJob(job, execution.executionScope(), execution.sourceAppId());
        if (!job.tenantId().equals(execution.tenantId()) || job.attempts() != execution.attempt()
                || !job.createdAt().equals(execution.runNow())
                || !Objects.equals(job.startedAt(), execution.startedAt())) {
            throw new IllegalStateException("cleanup worker attempt is stale");
        }
        return new LockedJob(job.versionNo(), job.timeoutAt());
    }
    public Position load(RetentionJobExecution execution, String stageCode) {
        AsyncJob job = find(execution.executionScope(), execution.tenantId(), execution.sourceAppId(), execution.jobId(), false);
        var step = job.steps().stream().filter(value -> value.stepName().equals(PREFIX + stageCode)).findFirst().orElse(null);
        if (step == null) { return Position.initial(); }
        Map<String, Object> values = step.resultPayload();
        RetentionCursor cursor = values.get("cursorEligibleAt") == null ? null
                : new RetentionCursor(Instant.parse(values.get("cursorEligibleAt").toString()), id(values, "cursorResourceId"));
        return new Position(id(values, "afterTenantId"), id(values, "tenantId"), id(values, "sourceAppId"), cursor,
                Boolean.TRUE.equals(values.get("shardCompleted")), step.status() == AsyncJobStepStatus.SUCCEEDED,
                count(values, "tenantCount"), new RetentionTargetSummary(count(values, "candidateCount"),
                count(values, "deletedCount"), count(values, "heldCount"), count(values, "blockedCount"), false, null));
    }
    public void save(RetentionJobExecution execution, String stageCode, Position position, Instant now) {
        AsyncJob current = find(execution.executionScope(), execution.tenantId(), execution.sourceAppId(), execution.jobId(), false);
        validateJob(current, execution.executionScope(), execution.sourceAppId());
        if (current.attempts() != execution.attempt()) { throw new IllegalStateException("cleanup worker attempt is stale"); }
        Map<String, Object> values = new LinkedHashMap<>();
        putId(values, "afterTenantId", position.afterTenantId());
        putId(values, "tenantId", position.tenantId());
        putId(values, "sourceAppId", position.sourceAppId());
        if (position.cursor() != null) {
            values.put("cursorEligibleAt", position.cursor().eligibleAt().toString());
            putId(values, "cursorResourceId", position.cursor().resourceId());
        }
        values.put("runNow", execution.runNow().toString());
        values.put("shardCompleted", position.shardCompleted());
        values.put("tenantCount", position.tenantCount());
        var summary = position.summary();
        values.put("candidateCount", summary.candidateCount());
        values.put("deletedCount", summary.deletedCount());
        values.put("heldCount", summary.heldCount());
        values.put("blockedCount", summary.blockedCount());
        progress.updateStepResult(current, PREFIX + stageCode,
                position.stageCompleted() ? AsyncJobStepStatus.SUCCEEDED : AsyncJobStepStatus.RUNNING, values, null);
    }
    private AsyncJob find(ExecutionScope scope, Long tenantId, Long appId, Long jobId, boolean forUpdate) {
        var job = scope == ExecutionScope.PLATFORM
                ? forUpdate ? jobs.findByIdForUpdate(tenantId, jobId) : jobs.findPlatformById(jobId)
                : forUpdate ? jobs.findByIdForUpdate(tenantId, appId, jobId)
                : jobs.findById(tenantId, appId, jobId);
        return job.orElseThrow(() -> new IllegalStateException("persisted cleanup job is missing"));
    }
    private void validateJob(AsyncJob job, ExecutionScope scope, Long appId) {
        if (job.executionScope() != scope || !Objects.equals(job.sourceAppId(), appId)
                || !TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(job.tenantId())
                || !DataRetentionAsyncJobHandler.JOB_TYPE.equals(job.jobType())
                || job.status() != AsyncJobStatus.RUNNING || job.cancellationRequestedAt() != null
                || job.timeoutAt() != null && !job.timeoutAt().isAfter(clock.instant())) {
            throw new IllegalStateException("persisted cleanup job is not a live authorized execution");
        }
    }
    private static void putId(Map<String, Object> values, String key, Long value) {
        if (value != null) { values.put(key, value.toString()); }
    }
    private static Long id(Map<String, Object> values, String key) {
        return values.get(key) == null ? null : Long.valueOf(values.get(key).toString());
    }
    private static long count(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value == null ? 0L : Long.parseLong(value.toString());
    }
}
