package io.saasforge.scheduledtask.core.service;

import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ScheduledTaskExecutionContext(
        ScheduledTaskSchedule schedule,
        Long triggerRecordId,
        Instant scheduledFireAt,
        Map<String, Object> payload,
        ScheduledTaskRequester requester
) {

    public ScheduledTaskExecutionContext {
        Objects.requireNonNull(schedule, "schedule must not be null");
        Objects.requireNonNull(triggerRecordId, "triggerRecordId must not be null");
        Objects.requireNonNull(scheduledFireAt, "scheduledFireAt must not be null");
        payload = Map.copyOf(Objects.requireNonNull(payload, "payload must not be null"));
        Objects.requireNonNull(requester, "requester must not be null");
    }
}
