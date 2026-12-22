package io.saasforge.scheduledtask.core.model;

import io.saasforge.security.ExecutionScope;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public final class ScheduledTaskSchedule {

    private static final int EXTERNAL_SCHEDULER_JOB_ID_MAX_LENGTH = 64;
    private static final String EXTERNAL_SCHEDULER_SYNC_FAILURE_MESSAGE = "external scheduler sync failed";

    private final Long id;
    private final Long tenantId;
    private final Long sourceAppId;
    private final ExecutionScope executionScope;
    private final Long definitionId;
    private String scheduleCode;
    private String scheduleName;
    private ScheduledTaskSchedulerType schedulerType;
    private ScheduledTaskExecutionMode executionMode;
    private ScheduledTaskScheduleType scheduleType;
    private String cronExpression;
    private Duration fixedDelay;
    private String timezone;
    private Map<String, Object> payload;
    private ScheduledTaskClusterPolicy clusterPolicy;
    private ScheduledTaskConcurrencyPolicy concurrencyPolicy;
    private ScheduledTaskMisfirePolicy misfirePolicy;
    private int maxAttempts;
    private Duration timeout;
    private ScheduledTaskScheduleStatus status;
    private Instant nextTriggerAt;
    private Instant lastTriggerAt;
    private final Instant createdAt;
    private Instant updatedAt;
    private long versionNo;
    private String externalSchedulerJobId;
    private ScheduledTaskExternalSyncStatus externalSchedulerSyncStatus;
    private Instant externalSchedulerSyncedAt;
    private String externalSchedulerError;

    private ScheduledTaskSchedule(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long definitionId,
            String scheduleCode,
            String scheduleName,
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskExecutionMode executionMode,
            ScheduledTaskScheduleType scheduleType,
            String cronExpression,
            Duration fixedDelay,
            String timezone,
            Map<String, Object> payload,
            ScheduledTaskClusterPolicy clusterPolicy,
            ScheduledTaskConcurrencyPolicy concurrencyPolicy,
            ScheduledTaskMisfirePolicy misfirePolicy,
            int maxAttempts,
            Duration timeout,
            ScheduledTaskScheduleStatus status,
            Instant nextTriggerAt,
            Instant lastTriggerAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            String externalSchedulerJobId,
            ScheduledTaskExternalSyncStatus externalSchedulerSyncStatus,
            Instant externalSchedulerSyncedAt,
            String externalSchedulerError,
            ExecutionScope executionScope
    ) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (timeout != null && (timeout.isZero() || timeout.isNegative())) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.executionScope = Objects.requireNonNull(executionScope, "executionScope must not be null");
        executionScope.validate(tenantId, sourceAppId);
        this.sourceAppId = sourceAppId;
        this.definitionId = Objects.requireNonNull(definitionId, "definitionId must not be null");
        this.scheduleCode = requireText(scheduleCode, "scheduleCode");
        this.scheduleName = requireText(scheduleName, "scheduleName");
        this.schedulerType = Objects.requireNonNull(schedulerType, "schedulerType must not be null");
        this.executionMode = Objects.requireNonNull(executionMode, "executionMode must not be null");
        this.scheduleType = Objects.requireNonNull(scheduleType, "scheduleType must not be null");
        this.cronExpression = cronExpression;
        this.fixedDelay = fixedDelay;
        this.timezone = requireText(timezone, "timezone");
        this.payload = Map.copyOf(Objects.requireNonNull(payload, "payload must not be null"));
        this.clusterPolicy = Objects.requireNonNull(clusterPolicy, "clusterPolicy must not be null");
        this.concurrencyPolicy = Objects.requireNonNull(concurrencyPolicy, "concurrencyPolicy must not be null");
        this.misfirePolicy = Objects.requireNonNull(misfirePolicy, "misfirePolicy must not be null");
        this.maxAttempts = maxAttempts;
        this.timeout = timeout;
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.nextTriggerAt = nextTriggerAt;
        this.lastTriggerAt = lastTriggerAt;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        this.versionNo = versionNo;
        this.externalSchedulerJobId = externalSchedulerJobId;
        this.externalSchedulerSyncStatus = Objects.requireNonNull(externalSchedulerSyncStatus,
                "externalSchedulerSyncStatus must not be null");
        this.externalSchedulerSyncedAt = externalSchedulerSyncedAt;
        this.externalSchedulerError = externalSchedulerError;
        validateSchedule(scheduleType, cronExpression, fixedDelay);
    }



    public static ScheduledTaskSchedule create(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long definitionId,
            String scheduleCode,
            String scheduleName,
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskExecutionMode executionMode,
            ScheduledTaskScheduleType scheduleType,
            String cronExpression,
            Duration fixedDelay,
            String timezone,
            Map<String, Object> payload,
            ScheduledTaskClusterPolicy clusterPolicy,
            ScheduledTaskConcurrencyPolicy concurrencyPolicy,
            ScheduledTaskMisfirePolicy misfirePolicy,
            int maxAttempts,
            Duration timeout,
            Instant now,
            ExecutionScope executionScope
    ) {
        return rehydrate(
                id,
                tenantId,
                sourceAppId,
                definitionId,
                scheduleCode,
                scheduleName,
                schedulerType,
                executionMode,
                scheduleType,
                cronExpression,
                fixedDelay,
                timezone,
                payload,
                clusterPolicy,
                concurrencyPolicy,
                misfirePolicy,
                maxAttempts,
                timeout,
                ScheduledTaskScheduleStatus.DISABLED,
                null,
                null,
                now,
                now,
                0,
                null,
                ScheduledTaskExternalSyncStatus.NOT_SYNCED,
                null,
                null,
                executionScope
        );
    }







    public static ScheduledTaskSchedule rehydrate(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long definitionId,
            String scheduleCode,
            String scheduleName,
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskExecutionMode executionMode,
            ScheduledTaskScheduleType scheduleType,
            String cronExpression,
            Duration fixedDelay,
            String timezone,
            Map<String, Object> payload,
            ScheduledTaskClusterPolicy clusterPolicy,
            ScheduledTaskConcurrencyPolicy concurrencyPolicy,
            ScheduledTaskMisfirePolicy misfirePolicy,
            int maxAttempts,
            Duration timeout,
            ScheduledTaskScheduleStatus status,
            Instant nextTriggerAt,
            Instant lastTriggerAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            String externalSchedulerJobId,
            ScheduledTaskExternalSyncStatus externalSchedulerSyncStatus,
            Instant externalSchedulerSyncedAt,
            String externalSchedulerError,
            ExecutionScope executionScope
    ) {
        return new ScheduledTaskSchedule(
                id,
                tenantId,
                sourceAppId,
                definitionId,
                scheduleCode,
                scheduleName,
                schedulerType,
                executionMode,
                scheduleType,
                cronExpression,
                fixedDelay,
                timezone,
                payload,
                clusterPolicy,
                concurrencyPolicy,
                misfirePolicy,
                maxAttempts,
                timeout,
                status,
                nextTriggerAt,
                lastTriggerAt,
                createdAt,
                updatedAt,
                versionNo,
                externalSchedulerJobId,
                externalSchedulerSyncStatus,
                externalSchedulerSyncedAt,
                externalSchedulerError,
                executionScope
        );
    }

    public void updateDetails(
            String scheduleName,
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskExecutionMode executionMode,
            ScheduledTaskScheduleType scheduleType,
            String cronExpression,
            Duration fixedDelay,
            String timezone,
            Map<String, Object> payload,
            ScheduledTaskClusterPolicy clusterPolicy,
            ScheduledTaskConcurrencyPolicy concurrencyPolicy,
            ScheduledTaskMisfirePolicy misfirePolicy,
            int maxAttempts,
            Duration timeout,
            Instant now
    ) {
        validateSchedule(scheduleType, cronExpression, fixedDelay);
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (timeout != null && (timeout.isZero() || timeout.isNegative())) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.scheduleName = requireText(scheduleName, "scheduleName");
        this.schedulerType = Objects.requireNonNull(schedulerType, "schedulerType must not be null");
        this.executionMode = Objects.requireNonNull(executionMode, "executionMode must not be null");
        this.scheduleType = Objects.requireNonNull(scheduleType, "scheduleType must not be null");
        this.cronExpression = cronExpression;
        this.fixedDelay = fixedDelay;
        this.timezone = requireText(timezone, "timezone");
        this.payload = Map.copyOf(Objects.requireNonNull(payload, "payload must not be null"));
        this.clusterPolicy = Objects.requireNonNull(clusterPolicy, "clusterPolicy must not be null");
        this.concurrencyPolicy = Objects.requireNonNull(concurrencyPolicy, "concurrencyPolicy must not be null");
        this.misfirePolicy = Objects.requireNonNull(misfirePolicy, "misfirePolicy must not be null");
        this.maxAttempts = maxAttempts;
        this.timeout = timeout;
        touch(now);
    }

    public void enable(Instant nextTriggerAt, Instant now) {
        status = ScheduledTaskScheduleStatus.ENABLED;
        this.nextTriggerAt = nextTriggerAt;
        touch(now);
    }

    public void disable(Instant now) {
        status = ScheduledTaskScheduleStatus.DISABLED;
        nextTriggerAt = null;
        touch(now);
    }

    public void markTriggered(Instant scheduledFireAt, Instant nextTriggerAt, Instant now) {
        lastTriggerAt = scheduledFireAt;
        if (nextTriggerAt != null) {
            this.nextTriggerAt = nextTriggerAt;
        }
        touch(now);
    }

    public void markNextTriggerAt(Instant nextTriggerAt, Instant now) {
        this.nextTriggerAt = nextTriggerAt;
        touch(now);
    }

    public void markExternalSchedulerSynced(String jobId, Instant now) {
        externalSchedulerJobId = requireTextWithinLength(jobId, "jobId", EXTERNAL_SCHEDULER_JOB_ID_MAX_LENGTH);
        externalSchedulerSyncStatus = ScheduledTaskExternalSyncStatus.SYNCED;
        externalSchedulerSyncedAt = Objects.requireNonNull(now, "now must not be null");
        externalSchedulerError = null;
        touch(now);
    }

    public void markExternalSchedulerDisabled(Instant now) {
        externalSchedulerSyncStatus = ScheduledTaskExternalSyncStatus.DISABLED;
        externalSchedulerSyncedAt = Objects.requireNonNull(now, "now must not be null");
        externalSchedulerError = null;
        touch(now);
    }

    public void markExternalSchedulerSyncFailed(String error, Instant now) {
        externalSchedulerSyncStatus = ScheduledTaskExternalSyncStatus.FAILED;
        externalSchedulerSyncedAt = Objects.requireNonNull(now, "now must not be null");
        externalSchedulerError = sanitizeExternalError(error);
        touch(now);
    }

    public void touch(Instant now) {
        updatedAt = Objects.requireNonNull(now, "now must not be null");
        versionNo += 1;
    }

    public boolean enabled() {
        return status == ScheduledTaskScheduleStatus.ENABLED;
    }

    public ScheduledTaskTriggerType triggerType() {
        return scheduleType == ScheduledTaskScheduleType.CRON
                ? ScheduledTaskTriggerType.CRON
                : scheduleType == ScheduledTaskScheduleType.FIXED_RATE
                ? ScheduledTaskTriggerType.FIXED_RATE
                : ScheduledTaskTriggerType.FIXED_DELAY;
    }

    private static void validateSchedule(
            ScheduledTaskScheduleType scheduleType,
            String cronExpression,
            Duration fixedDelay
    ) {
        if (scheduleType == ScheduledTaskScheduleType.CRON && (cronExpression == null || cronExpression.isBlank())) {
            throw new IllegalArgumentException("cronExpression must not be blank for cron schedule");
        }
        if (scheduleType != ScheduledTaskScheduleType.CRON
                && (fixedDelay == null || fixedDelay.isZero() || fixedDelay.isNegative())) {
            throw new IllegalArgumentException("fixedDelay must be positive for fixed schedule");
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }

    private static String requireTextWithinLength(String value, String field, int maxLength) {
        String text = requireText(value, field);
        if (text.length() > maxLength) {
            throw new IllegalArgumentException(field + " must not exceed " + maxLength + " characters");
        }
        return text;
    }

    private static String sanitizeExternalError(String error) {
        return EXTERNAL_SCHEDULER_SYNC_FAILURE_MESSAGE;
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

    public Long definitionId() {
        return definitionId;
    }

    public String scheduleCode() {
        return scheduleCode;
    }

    public String scheduleName() {
        return scheduleName;
    }

    public ScheduledTaskSchedulerType schedulerType() {
        return schedulerType;
    }

    public ScheduledTaskExecutionMode executionMode() {
        return executionMode;
    }

    public ScheduledTaskScheduleType scheduleType() {
        return scheduleType;
    }

    public String cronExpression() {
        return cronExpression;
    }

    public Duration fixedDelay() {
        return fixedDelay;
    }

    public String timezone() {
        return timezone;
    }

    public Map<String, Object> payload() {
        return payload;
    }

    public ScheduledTaskClusterPolicy clusterPolicy() {
        return clusterPolicy;
    }

    public ScheduledTaskConcurrencyPolicy concurrencyPolicy() {
        return concurrencyPolicy;
    }

    public ScheduledTaskMisfirePolicy misfirePolicy() {
        return misfirePolicy;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public Duration timeout() {
        return timeout;
    }

    public ScheduledTaskScheduleStatus status() {
        return status;
    }

    public Instant nextTriggerAt() {
        return nextTriggerAt;
    }

    public Instant lastTriggerAt() {
        return lastTriggerAt;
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

    public String externalSchedulerJobId() {
        return externalSchedulerJobId;
    }

    public ScheduledTaskExternalSyncStatus externalSchedulerSyncStatus() {
        return externalSchedulerSyncStatus;
    }

    public Instant externalSchedulerSyncedAt() {
        return externalSchedulerSyncedAt;
    }

    public String externalSchedulerError() {
        return externalSchedulerError;
    }
}
