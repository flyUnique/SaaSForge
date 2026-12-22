package io.saasforge.scheduledtask.core.service;

import io.saasforge.security.ExecutionScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;

import java.time.Instant;
import java.util.Objects;

public record TriggerScheduledTaskCommand(
        Long tenantId,
        Long sourceAppId,
        Long scheduleId,
        ScheduledTaskSchedulerType schedulerType,
        ScheduledTaskTriggerType triggerType,
        Instant scheduledFireAt,
        Instant nextFireAt,
        String nodeId,
        String fireInstanceKey,
        ScheduledTaskRequester requester,
        ExecutionScope executionScope
) {

    public TriggerScheduledTaskCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        Objects.requireNonNull(scheduleId, "scheduleId must not be null");
        Objects.requireNonNull(schedulerType, "schedulerType must not be null");
        Objects.requireNonNull(triggerType, "triggerType must not be null");
        Objects.requireNonNull(scheduledFireAt, "scheduledFireAt must not be null");
        nodeId = requireText(nodeId, "nodeId");
        fireInstanceKey = requireText(fireInstanceKey, "fireInstanceKey");
        Objects.requireNonNull(requester, "requester must not be null");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
