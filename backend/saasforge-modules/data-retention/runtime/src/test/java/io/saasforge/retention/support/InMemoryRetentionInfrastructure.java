package io.saasforge.retention.support;

import io.saasforge.retention.application.RetentionExecutionLock;
import io.saasforge.retention.application.RetentionJobExecution;
import io.saasforge.retention.application.RetentionScanProgressStore;
import io.saasforge.security.ExecutionScope;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/** Explicit test-only infrastructure; application assembly requires real persisted async jobs and database locks. */
public final class InMemoryRetentionInfrastructure implements RetentionExecutionLock, RetentionScanProgressStore {
    private final Map<String, Position> records = new HashMap<>();
    private final Instant runNow;
    public InMemoryRetentionInfrastructure() { this(Instant.parse("2026-10-16T00:00:00Z")); }
    public InMemoryRetentionInfrastructure(Instant runNow) { this.runNow = runNow; }
    public void configureTimeout(java.time.Duration remainingBudget) { }
    public void lockResource(Long tenantId, Long sourceAppId, String resourceTargetCode) { }
    public RetentionJobExecution execution(ExecutionScope scope, Long sourceAppId, Long jobId) {
        return new RetentionJobExecution(scope, 1L, sourceAppId, jobId, 1, runNow);
    }
    public LockedJob lockExecution(RetentionJobExecution execution) { return null; }
    public Position load(RetentionJobExecution execution, String stage) { return records.getOrDefault(execution.jobId() + ":" + stage, Position.initial()); }
    public void save(RetentionJobExecution execution, String stage, Position position, Instant now) { records.put(execution.jobId() + ":" + stage, position); }
}
