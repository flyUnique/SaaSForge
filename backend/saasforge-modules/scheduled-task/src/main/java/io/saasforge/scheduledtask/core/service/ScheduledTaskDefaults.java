package io.saasforge.scheduledtask.core.service;

import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;

public record ScheduledTaskDefaults(
        ScheduledTaskSchedulerType schedulerType
) {

    public ScheduledTaskDefaults {
        schedulerType = schedulerType == null ? ScheduledTaskSchedulerType.SPRING : schedulerType;
    }

    public static ScheduledTaskDefaults standard() {
        return new ScheduledTaskDefaults(ScheduledTaskSchedulerType.SPRING);
    }
}
