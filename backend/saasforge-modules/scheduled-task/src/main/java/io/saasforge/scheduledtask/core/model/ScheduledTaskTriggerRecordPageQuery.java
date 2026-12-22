package io.saasforge.scheduledtask.core.model;

public record ScheduledTaskTriggerRecordPageQuery(
        Long tenantId,
        Long sourceAppId,
        Long scheduleId,
        ScheduledTaskTriggerStatus status,
        int pageNo,
        int pageSize
) {

    public ScheduledTaskTriggerRecordPageQuery {
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be positive");
        }
        if (pageSize < 1 || pageSize > 200) {
            throw new IllegalArgumentException("pageSize must be between 1 and 200");
        }
    }
}
