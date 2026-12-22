package io.saasforge.scheduledtask.adapter.scheduler.xxl;

import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskConflictException;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

public final class XxlJobScheduleSynchronizer {

    private final XxlJobAdminClient admin;
    private final ScheduledTaskScheduleRepository schedules;
    private final ScheduledTaskXxlJobProperties properties;
    private final Clock clock;

    public XxlJobScheduleSynchronizer(
            XxlJobAdminClient admin,
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskXxlJobProperties properties,
            Clock clock
    ) {
        this.admin = Objects.requireNonNull(admin, "admin must not be null");
        this.schedules = Objects.requireNonNull(schedules, "schedules must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public ScheduledTaskSchedule sync(ScheduledTaskSchedule schedule) {
        return synchronize(schedule, true);
    }

    private ScheduledTaskSchedule synchronize(ScheduledTaskSchedule schedule, boolean reconcileOnConflict) {
        Objects.requireNonNull(schedule, "schedule must not be null");
        if (schedule.schedulerType() != ScheduledTaskSchedulerType.XXL_JOB) {
            return schedule;
        }
        return schedule.status() == ScheduledTaskScheduleStatus.ENABLED
                ? upsertAndStart(schedule, reconcileOnConflict)
                : stop(schedule, reconcileOnConflict);
    }

    public ScheduledTaskSchedule stop(ScheduledTaskSchedule schedule) {
        return stop(schedule, true);
    }

    private ScheduledTaskSchedule stop(ScheduledTaskSchedule schedule, boolean reconcileOnConflict) {
        Objects.requireNonNull(schedule, "schedule must not be null");
        long expectedVersionNo = schedule.versionNo();
        String jobId = schedule.externalSchedulerJobId();
        if (schedule.schedulerType() != ScheduledTaskSchedulerType.XXL_JOB
                && (jobId == null || jobId.isBlank())) {
            return schedule;
        }
        XxlJobAdminResult result = jobId == null || jobId.isBlank()
                ? XxlJobAdminResult.succeeded()
                : admin.stop(jobId);
        if (!result.success()) {
            schedule.markExternalSchedulerSyncFailed(result.message(), clock.instant());
            return persist(schedule, expectedVersionNo, reconcileOnConflict);
        }
        schedule.markExternalSchedulerDisabled(clock.instant());
        return persist(schedule, expectedVersionNo, reconcileOnConflict);
    }

    private ScheduledTaskSchedule upsertAndStart(ScheduledTaskSchedule schedule, boolean reconcileOnConflict) {
        long expectedVersionNo = schedule.versionNo();
        String jobId = schedule.externalSchedulerJobId();
        if (jobId == null || jobId.isBlank()) {
            XxlJobAdminResult addResult = admin.add(toJob(schedule));
            if (!addResult.success()) {
                return markFailed(schedule, expectedVersionNo, addResult.message(), reconcileOnConflict);
            }
            jobId = addResult.jobId().orElse(null);
            if (jobId == null || jobId.isBlank()) {
                return markFailed(schedule, expectedVersionNo, "xxl-job admin add response missing job ID", reconcileOnConflict);
            }
            schedule.markExternalSchedulerSynced(jobId, clock.instant());
        } else {
            XxlJobAdminResult updateResult = admin.update(jobId, toJob(schedule));
            if (!updateResult.success()) {
                return markFailed(schedule, expectedVersionNo, updateResult.message(), reconcileOnConflict);
            }
        }

        XxlJobAdminResult startResult = admin.start(jobId);
        if (!startResult.success()) {
            return markFailed(schedule, expectedVersionNo, startResult.message(), reconcileOnConflict);
        }
        schedule.markExternalSchedulerSynced(jobId, clock.instant());
        return persist(schedule, expectedVersionNo, reconcileOnConflict);
    }

    private ScheduledTaskSchedule markFailed(
            ScheduledTaskSchedule schedule,
            long expectedVersionNo,
            String error,
            boolean reconcileOnConflict
    ) {
        schedule.markExternalSchedulerSyncFailed(error, clock.instant());
        return persist(schedule, expectedVersionNo, reconcileOnConflict);
    }

    private ScheduledTaskSchedule persist(
            ScheduledTaskSchedule schedule,
            long expectedVersionNo,
            boolean reconcileOnConflict
    ) {
        if (!schedules.updateIfVersionMatches(schedule, expectedVersionNo)) {
            if (reconcileOnConflict) {
                reconcileAfterConflict(schedule);
            }
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_SCHEDULE_CONFLICT");
        }
        return schedule;
    }

    private void reconcileAfterConflict(ScheduledTaskSchedule staleSchedule) {
        String staleJobId = staleSchedule.externalSchedulerJobId();
        Optional<ScheduledTaskSchedule> current = schedules.findById(staleSchedule.tenantId(), staleSchedule.id());
        if (current.isEmpty()
                || current.get().schedulerType() != ScheduledTaskSchedulerType.XXL_JOB
                || current.get().status() != ScheduledTaskScheduleStatus.ENABLED) {
            current.ifPresent(schedule -> stopExternalJob(schedule, staleJobId));
            return;
        }
        ScheduledTaskSchedule currentSchedule = current.get();
        if (!Objects.equals(staleJobId, currentSchedule.externalSchedulerJobId())
                && !stopExternalJob(currentSchedule, staleJobId)) {
            return;
        }
        try {
            synchronize(currentSchedule, false);
        } catch (ScheduledTaskConflictException ignored) {
            // A newer write won again; this bounded reconciliation must not overwrite it.
        }
    }

    private boolean stopExternalJob(ScheduledTaskSchedule currentSchedule, String jobId) {
        XxlJobAdminResult result = jobId == null || jobId.isBlank()
                ? XxlJobAdminResult.succeeded()
                : admin.stop(jobId);
        if (result.success()) {
            return true;
        }
        long expectedVersionNo = currentSchedule.versionNo();
        currentSchedule.markExternalSchedulerSyncFailed("xxl-job stale job cleanup failed", clock.instant());
        schedules.updateIfVersionMatches(currentSchedule, expectedVersionNo);
        return false;
    }

    private XxlJobAdminJob toJob(ScheduledTaskSchedule schedule) {
        return new XxlJobAdminJob(
                properties.getAdmin().getJobGroupId(),
                schedule.scheduleName(),
                properties.getAdmin().getAuthor(),
                schedule.scheduleType() == ScheduledTaskScheduleType.CRON ? "CRON" : "FIX_RATE",
                schedule.scheduleType() == ScheduledTaskScheduleType.CRON
                        ? schedule.cronExpression()
                        : String.valueOf(schedule.fixedDelay().toSeconds()),
                schedule.misfirePolicy() == ScheduledTaskMisfirePolicy.FIRE_ONCE ? "FIRE_ONCE" : "DO_NOTHING",
                schedule.clusterPolicy() == ScheduledTaskClusterPolicy.SINGLETON ? "FIRST" : "ROUND",
                XxlJobScheduledTaskHandler.HANDLER_NAME,
                "{\"scheduleId\":\"%s\"}".formatted(schedule.id()),
                schedule.concurrencyPolicy() == ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING
                        ? "DISCARD_LATER"
                        : "SERIAL_EXECUTION",
                schedule.timeout() == null ? 0 : Math.toIntExact(schedule.timeout().toSeconds()),
                0
        );
    }
}
