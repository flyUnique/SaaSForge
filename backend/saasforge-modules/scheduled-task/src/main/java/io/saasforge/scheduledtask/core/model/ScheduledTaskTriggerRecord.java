package io.saasforge.scheduledtask.core.model;

import io.saasforge.security.ExecutionScope;
import io.saasforge.security.TraceContext;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public final class ScheduledTaskTriggerRecord {

    private final Long id;
    private final Long tenantId;
    private final Long sourceAppId;
    private final ExecutionScope executionScope;
    private final Long scheduleId;
    private final Long definitionId;
    private final ScheduledTaskSchedulerType schedulerType;
    private final ScheduledTaskExecutionMode executionMode;
    private final ScheduledTaskTriggerType triggerType;
    private final Instant scheduledFireAt;
    private final Instant actualFireAt;
    private final String nodeId;
    private final String fireInstanceKey;
    private final String traceId;
    private ScheduledTaskTriggerStatus status;
    private Long asyncJobId;
    private Map<String, Object> resultSummary;
    private String errorCode;
    private String errorMessage;
    private Instant finishedAt;
    private final Instant createdAt;
    private Instant updatedAt;
    private long versionNo;

    private ScheduledTaskTriggerRecord(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long scheduleId,
            Long definitionId,
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskExecutionMode executionMode,
            ScheduledTaskTriggerType triggerType,
            Instant scheduledFireAt,
            Instant actualFireAt,
            String nodeId,
            String fireInstanceKey,
            String traceId,
            ScheduledTaskTriggerStatus status,
            Long asyncJobId,
            Map<String, Object> resultSummary,
            String errorCode,
            String errorMessage,
            Instant finishedAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            ExecutionScope executionScope
    ) {
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.executionScope = Objects.requireNonNull(executionScope, "executionScope must not be null");
        executionScope.validate(tenantId, sourceAppId);
        this.sourceAppId = sourceAppId;
        this.scheduleId = Objects.requireNonNull(scheduleId, "scheduleId must not be null");
        this.definitionId = Objects.requireNonNull(definitionId, "definitionId must not be null");
        this.schedulerType = Objects.requireNonNull(schedulerType, "schedulerType must not be null");
        this.executionMode = Objects.requireNonNull(executionMode, "executionMode must not be null");
        this.triggerType = Objects.requireNonNull(triggerType, "triggerType must not be null");
        this.scheduledFireAt = Objects.requireNonNull(scheduledFireAt, "scheduledFireAt must not be null");
        this.actualFireAt = Objects.requireNonNull(actualFireAt, "actualFireAt must not be null");
        this.nodeId = requireText(nodeId, "nodeId");
        this.fireInstanceKey = requireText(fireInstanceKey, "fireInstanceKey");
        this.traceId = requireText(traceId, "traceId");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.asyncJobId = asyncJobId;
        this.resultSummary = Map.copyOf(Objects.requireNonNull(resultSummary, "resultSummary must not be null"));
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.finishedAt = finishedAt;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        this.versionNo = versionNo;
    }

    public static ScheduledTaskTriggerRecord createRunning(
            Long id,
            ScheduledTaskSchedule schedule,
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskTriggerType triggerType,
            Instant scheduledFireAt,
            Instant actualFireAt,
            String nodeId,
            String fireInstanceKey,
            String traceId
    ) {
        Objects.requireNonNull(schedule, "schedule must not be null");
        return rehydrate(
                id,
                schedule.tenantId(),
                schedule.sourceAppId(),
                schedule.id(),
                schedule.definitionId(),
                schedulerType,
                schedule.executionMode(),
                triggerType,
                scheduledFireAt,
                actualFireAt,
                nodeId,
                fireInstanceKey,
                traceId,
                ScheduledTaskTriggerStatus.RUNNING,
                null,
                Map.of(),
                null,
                null,
                null,
                actualFireAt,
                actualFireAt,
                0,
                schedule.executionScope()
        );
    }

    public static ScheduledTaskTriggerRecord rehydrate(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long scheduleId,
            Long definitionId,
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskExecutionMode executionMode,
            ScheduledTaskTriggerType triggerType,
            Instant scheduledFireAt,
            Instant actualFireAt,
            String nodeId,
            String fireInstanceKey,
            String traceId,
            ScheduledTaskTriggerStatus status,
            Long asyncJobId,
            Map<String, Object> resultSummary,
            String errorCode,
            String errorMessage,
            Instant finishedAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            ExecutionScope executionScope
    ) {
        return new ScheduledTaskTriggerRecord(
                id,
                tenantId,
                sourceAppId,
                scheduleId,
                definitionId,
                schedulerType,
                executionMode,
                triggerType,
                scheduledFireAt,
                actualFireAt,
                nodeId,
                fireInstanceKey,
                traceId,
                status,
                asyncJobId,
                resultSummary,
                errorCode,
                errorMessage,
                finishedAt,
                createdAt,
                updatedAt,
                versionNo,
                executionScope
        );
    }

    public void markAsyncJobSubmitted(Long asyncJobId, Instant now) {
        this.asyncJobId = Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
        resultSummary = Map.of("asyncJobId", asyncJobId);
        errorCode = null;
        errorMessage = null;
        finishedAt = null;
        touch(now);
    }

    public void markSucceeded(Map<String, Object> resultSummary, Instant now) {
        status = ScheduledTaskTriggerStatus.SUCCEEDED;
        this.resultSummary = Map.copyOf(Objects.requireNonNull(resultSummary, "resultSummary must not be null"));
        errorCode = null;
        errorMessage = null;
        finishedAt = Objects.requireNonNull(now, "now must not be null");
        touch(now);
    }

    public void markFailed(String errorCode, String errorMessage, Instant now) {
        markFailed(errorCode, errorMessage, Map.of(), now);
    }

    public void markFailed(String errorCode, String errorMessage, Map<String, Object> resultSummary, Instant now) {
        status = ScheduledTaskTriggerStatus.FAILED;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.resultSummary = Map.copyOf(Objects.requireNonNull(resultSummary, "resultSummary must not be null"));
        finishedAt = Objects.requireNonNull(now, "now must not be null");
        touch(now);
    }

    public void markSkipped(String reason, Instant now) {
        status = ScheduledTaskTriggerStatus.SKIPPED;
        resultSummary = Map.of("reason", Objects.requireNonNull(reason, "reason must not be null"));
        finishedAt = Objects.requireNonNull(now, "now must not be null");
        touch(now);
    }

    private void touch(Instant now) {
        updatedAt = Objects.requireNonNull(now, "now must not be null");
        versionNo += 1;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }

    public Long id() {
        return id;
    }

    public Long tenantId() {
        return tenantId;
    }

    public ExecutionScope executionScope() {
        return executionScope;
    }

    public Long sourceAppId() {
        return sourceAppId;
    }

    public Long scheduleId() {
        return scheduleId;
    }

    public Long definitionId() {
        return definitionId;
    }

    public ScheduledTaskSchedulerType schedulerType() {
        return schedulerType;
    }

    public ScheduledTaskExecutionMode executionMode() {
        return executionMode;
    }

    public ScheduledTaskTriggerType triggerType() {
        return triggerType;
    }

    public Instant scheduledFireAt() {
        return scheduledFireAt;
    }

    public Instant actualFireAt() {
        return actualFireAt;
    }

    public String nodeId() {
        return nodeId;
    }

    public String fireInstanceKey() {
        return fireInstanceKey;
    }

    public String traceId() {
        return traceId;
    }

    public ScheduledTaskTriggerStatus status() {
        return status;
    }

    public Long asyncJobId() {
        return asyncJobId;
    }

    public Map<String, Object> resultSummary() {
        return resultSummary;
    }

    public String errorCode() {
        return errorCode;
    }

    public String errorMessage() {
        return errorMessage;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long versionNo() {
        return versionNo;
    }
}
