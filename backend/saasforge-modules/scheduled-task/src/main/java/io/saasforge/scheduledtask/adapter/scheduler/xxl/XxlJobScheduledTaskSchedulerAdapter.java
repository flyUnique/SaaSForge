package io.saasforge.scheduledtask.adapter.scheduler.xxl;

import io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.port.ScheduledTaskSchedulerAdapter;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class XxlJobScheduledTaskSchedulerAdapter implements ScheduledTaskSchedulerAdapter {

    private final XxlJobScheduleSynchronizer synchronizer;
    private final ConcurrentMap<Long, ScheduledTaskSchedule> knownSchedules = new ConcurrentHashMap<>();

    public XxlJobScheduledTaskSchedulerAdapter(XxlJobScheduleSynchronizer synchronizer) {
        this.synchronizer = Objects.requireNonNull(synchronizer, "synchronizer must not be null");
    }

    @Override
    public ScheduledTaskSchedulerType schedulerType() {
        return ScheduledTaskSchedulerType.XXL_JOB;
    }

    @Override
    public void register(ScheduledTaskSchedule schedule) {
        refresh(schedule);
    }

    @Override
    public void unregister(Long scheduleId) {
        ScheduledTaskSchedule schedule = knownSchedules.remove(Objects.requireNonNull(scheduleId, "scheduleId must not be null"));
        if (schedule != null) {
            synchronizer.stop(schedule);
        }
    }

    @Override
    public void refresh(ScheduledTaskSchedule schedule) {
        Objects.requireNonNull(schedule, "schedule must not be null");
        if (schedule.schedulerType() != ScheduledTaskSchedulerType.XXL_JOB) {
            knownSchedules.remove(schedule.id());
            if (hasActiveExternalJob(schedule)) {
                synchronizer.stop(schedule);
            }
            return;
        }
        knownSchedules.put(schedule.id(), schedule);
        synchronizer.sync(schedule);
    }

    private static boolean hasActiveExternalJob(ScheduledTaskSchedule schedule) {
        String jobId = schedule.externalSchedulerJobId();
        return jobId != null && !jobId.isBlank()
                && schedule.externalSchedulerSyncStatus() != ScheduledTaskExternalSyncStatus.DISABLED;
    }
}
