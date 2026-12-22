package io.saasforge.iam.core.directory;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import java.time.Instant;
import java.util.Objects;

public record DirectorySyncRun(Long runId, DirectorySourceKey sourceKey, Long sourceAppId, Long tenantId,
        String requestKey, Long jobId, MetadataMaintenanceActor requestedBy, Instant requestedAt,
        String executionReference, DirectorySyncRunStatus status, int attempt, Long sourceTotal, boolean scanComplete,
        DirectorySyncCounts counts, Instant startedAt, Instant completedAt, Instant leaseExpiresAt,
        long fenceNo, String lastErrorCode, long versionNo) {
    public DirectorySyncRun {
        Objects.requireNonNull(sourceKey); Objects.requireNonNull(requestedBy); Objects.requireNonNull(requestedAt);
        Objects.requireNonNull(status); Objects.requireNonNull(counts);
        if (runId == null || runId <= 0 || sourceAppId == null || sourceAppId <= 0 || tenantId == null || tenantId <= 0
                || requestKey == null || requestKey.isBlank() || requestKey.length() > 120
                || jobId != null && jobId <= 0 || attempt < 0 || fenceNo < 0 || versionNo < 0
                || sourceTotal != null && sourceTotal < 0 || status.terminal() != (completedAt != null)
                || status == DirectorySyncRunStatus.RUNNING && (jobId == null || attempt < 1 || fenceNo < 1
                        || startedAt == null || leaseExpiresAt == null || executionReference == null || executionReference.isBlank())
                || (status == DirectorySyncRunStatus.COMPLETED || status == DirectorySyncRunStatus.COMPLETED_WITH_ISSUES)
                        && (!scanComplete || sourceTotal == null || counts.processed() != sourceTotal)) {
            throw new IllegalArgumentException("Invalid directory run");
        }
    }
    public void requireFence(DirectorySyncExecution execution, Instant now) {
        if (status != DirectorySyncRunStatus.RUNNING || !runId.equals(execution.runId())
                || !sourceAppId.equals(execution.sourceApp().appId()) || !tenantId.equals(execution.operationTenantId())
                || !Objects.equals(jobId, execution.jobId()) || attempt != execution.attempt()
                || fenceNo != execution.fenceNo() || leaseExpiresAt == null || !now.isBefore(leaseExpiresAt)) {
            throw new IllegalStateException("DIRECTORY_EXECUTION_FENCE_LOST");
        }
    }

    public static DirectorySyncRun queued(Long id, DirectorySourceKey key, Long appId, Long tenantId,
            String requestKey, MetadataMaintenanceActor actor, Instant now) {
        return new DirectorySyncRun(id, key, appId, tenantId, requestKey, null, actor, now, null,
                DirectorySyncRunStatus.QUEUED, 0, null, false, DirectorySyncCounts.empty(), null, null, null, 0, null, 0);
    }
    public DirectorySyncRun attachJob(Long id) {
        if (status != DirectorySyncRunStatus.QUEUED || jobId != null) { throw new IllegalStateException("DIRECTORY_JOB_ALREADY_BOUND"); }
        return new DirectorySyncRun(runId, sourceKey, sourceAppId, tenantId, requestKey, id, requestedBy, requestedAt,
                null, status, attempt, sourceTotal, scanComplete, counts, startedAt, null, null, fenceNo, null, versionNo + 1);
    }
    public DirectorySyncRun claim(Long actualJobId, int actualAttempt, Instant now, Instant leaseEnd) {
        if (status.terminal() || !Objects.equals(jobId, actualJobId) || actualAttempt <= attempt
                || leaseExpiresAt != null && now.isBefore(leaseExpiresAt) || !now.isBefore(leaseEnd)) {
            throw new IllegalStateException("DIRECTORY_SOURCE_BUSY_OR_STALE_ATTEMPT");
        }
        return new DirectorySyncRun(runId, sourceKey, sourceAppId, tenantId, requestKey, jobId, requestedBy, requestedAt,
                "async-job:" + jobId + ":attempt:" + actualAttempt, DirectorySyncRunStatus.RUNNING, actualAttempt,
                null, false, DirectorySyncCounts.empty(), now, null, leaseEnd, Math.incrementExact(fenceNo), null, versionNo + 1);
    }
    public DirectorySyncRun record(DirectoryImportResult.Outcome outcome, Long total, Instant leaseEnd) {
        return running(counts.add(outcome), total, leaseEnd, null);
    }
    public DirectorySyncRun incomplete(String error, Instant now) { return running(counts, sourceTotal, now, error); }
    private DirectorySyncRun running(DirectorySyncCounts nextCounts, Long total, Instant leaseEnd, String error) {
        if (status != DirectorySyncRunStatus.RUNNING) { throw new IllegalStateException("DIRECTORY_RUN_NOT_RUNNING"); }
        return new DirectorySyncRun(runId, sourceKey, sourceAppId, tenantId, requestKey, jobId, requestedBy, requestedAt,
                executionReference, status, attempt, total, false, nextCounts, startedAt, null, leaseEnd, fenceNo, error, versionNo + 1);
    }
    public DirectorySyncRun complete(long total, Instant now) {
        if (status != DirectorySyncRunStatus.RUNNING || counts.processed() != total) {
            throw new IllegalStateException("DIRECTORY_SCAN_COUNT_MISMATCH");
        }
        var terminal = counts.conflict() + counts.failed() == 0 ? DirectorySyncRunStatus.COMPLETED : DirectorySyncRunStatus.COMPLETED_WITH_ISSUES;
        return new DirectorySyncRun(runId, sourceKey, sourceAppId, tenantId, requestKey, jobId, requestedBy, requestedAt,
                executionReference, terminal, attempt, total, true, counts, startedAt, now, null, fenceNo, null, versionNo + 1);
    }
    public DirectorySyncRun failFromTerminalJob(String code, Instant now) {
        if (status.terminal()) { return this; }
        return new DirectorySyncRun(runId, sourceKey, sourceAppId, tenantId, requestKey, jobId, requestedBy, requestedAt,
                executionReference, DirectorySyncRunStatus.FAILED, attempt, sourceTotal, false, counts, startedAt, now,
                null, fenceNo, code, versionNo + 1);
    }
}
