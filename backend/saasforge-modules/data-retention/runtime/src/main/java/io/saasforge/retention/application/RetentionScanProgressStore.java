package io.saasforge.retention.application;

import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionTargetSummary;
import io.saasforge.security.ExecutionScope;

import java.time.Instant;

/** A fixed number of stage checkpoints in the existing cleanup async job, independent of scanned row count. */
public interface RetentionScanProgressStore {
    record Position(Long afterTenantId, Long tenantId, Long sourceAppId, RetentionCursor cursor,
                    boolean shardCompleted, boolean stageCompleted, long tenantCount, RetentionTargetSummary summary) {
        public static Position initial() {
            return new Position(null, null, null, null, false, false, 0,
                    new RetentionTargetSummary(0, 0, 0, 0, false, null));
        }
    }
    RetentionJobExecution execution(ExecutionScope scope, Long sourceAppId, Long currentJobId);
    /** Locks the persisted job and rejects stale attempts, cancellation and invalid scope before any mutation. */
    LockedJob lockExecution(RetentionJobExecution execution);

    record LockedJob(long versionNo, Instant timeoutAt) { }
    Position load(RetentionJobExecution execution, String stageCode);
    void save(RetentionJobExecution execution, String stageCode, Position position, Instant now);
}
