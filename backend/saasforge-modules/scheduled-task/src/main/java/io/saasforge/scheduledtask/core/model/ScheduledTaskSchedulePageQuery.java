package io.saasforge.scheduledtask.core.model;

public record ScheduledTaskSchedulePageQuery(
        Long tenantId,
        Long sourceAppId,
        String keyword,
        Boolean enabled,
        ScheduledTaskSchedulerType schedulerType,
        String definitionCode,
        int pageNo,
        int pageSize
) {

    public ScheduledTaskSchedulePageQuery {
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be positive");
        }
        if (pageSize < 1 || pageSize > 200) {
            throw new IllegalArgumentException("pageSize must be between 1 and 200");
        }
    }
}
