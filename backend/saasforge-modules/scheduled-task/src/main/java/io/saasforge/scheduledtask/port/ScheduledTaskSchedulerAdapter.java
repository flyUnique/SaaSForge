package io.saasforge.scheduledtask.port;

import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;

public interface ScheduledTaskSchedulerAdapter {

    ScheduledTaskSchedulerType schedulerType();

    void register(ScheduledTaskSchedule schedule);

    void unregister(Long scheduleId);

    void refresh(ScheduledTaskSchedule schedule);
}
