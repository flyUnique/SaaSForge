package io.saasforge.scheduledtask.core.model;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

public record ScheduledTaskDefinitionDescriptor(
        String taskCode,
        String taskName,
        ScheduledTaskSource taskSource,
        String handlerKey,
        ScheduledTaskExecutionMode defaultExecutionMode,
        ScheduledTaskScheduleType defaultScheduleType,
        String defaultCronExpression,
        Duration defaultFixedDelay,
        String defaultTimezone,
        Map<String, Object> paramSchema,
        Map<String, Object> defaultPayload,
        boolean allowTenantSchedule
) {

    public ScheduledTaskDefinitionDescriptor {
        taskCode = requireText(taskCode, "taskCode");
        taskName = requireText(taskName, "taskName");
        taskSource = Objects.requireNonNull(taskSource, "taskSource must not be null");
        defaultExecutionMode = Objects.requireNonNull(defaultExecutionMode, "defaultExecutionMode must not be null");
        defaultScheduleType = Objects.requireNonNull(defaultScheduleType, "defaultScheduleType must not be null");
        defaultTimezone = requireText(defaultTimezone, "defaultTimezone");
        paramSchema = Map.copyOf(Objects.requireNonNull(paramSchema, "paramSchema must not be null"));
        defaultPayload = Map.copyOf(Objects.requireNonNull(defaultPayload, "defaultPayload must not be null"));
        validateSchedule(defaultScheduleType, defaultCronExpression, defaultFixedDelay);
    }

    private static void validateSchedule(
            ScheduledTaskScheduleType scheduleType,
            String cronExpression,
            Duration fixedDelay
    ) {
        if (scheduleType == ScheduledTaskScheduleType.CRON && (cronExpression == null || cronExpression.isBlank())) {
            throw new IllegalArgumentException("cronExpression must not be blank for cron definition");
        }
        if (scheduleType != ScheduledTaskScheduleType.CRON
                && (fixedDelay == null || fixedDelay.isZero() || fixedDelay.isNegative())) {
            throw new IllegalArgumentException("fixedDelay must be positive for fixed schedule definition");
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
