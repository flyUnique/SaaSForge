package io.saasforge.scheduledtask.core.service;

import io.saasforge.security.ExecutionScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

public record CreateScheduledTaskScheduleCommand(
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
        ExecutionScope executionScope
) {

    public CreateScheduledTaskScheduleCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        Objects.requireNonNull(clusterPolicy, "clusterPolicy must not be null");
        payload = Map.copyOf(Objects.requireNonNull(payload, "payload must not be null"));
    }
}
