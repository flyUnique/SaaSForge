package io.saasforge.reporting.adapter.scheduledtask;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.reporting.application.port.ReportSchedulePort;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.core.service.CreateScheduledTaskScheduleCommand;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskRequester;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.core.service.TriggerScheduledTaskCommand;
import io.saasforge.scheduledtask.core.service.UpdateScheduledTaskScheduleCommand;
import io.saasforge.scheduledtask.port.ScheduledTaskSchedulerAdapter;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ScheduledTaskReportScheduleAdapter implements ReportSchedulePort {

    private final ScheduledTaskDefinitionService definitions;
    private final ScheduledTaskScheduleService schedules;
    private final ScheduledTaskTriggerOrchestrator triggers;
    private final ScheduledTaskTriggerRecordRepository triggerRecords;
    private final List<ScheduledTaskSchedulerAdapter> schedulerAdapters;
    private final Clock clock;
    private final io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity node;

    public ScheduledTaskReportScheduleAdapter(
            ScheduledTaskDefinitionService definitions,
            ScheduledTaskScheduleService schedules,
            ScheduledTaskTriggerOrchestrator triggers,
            ScheduledTaskTriggerRecordRepository triggerRecords,
            List<ScheduledTaskSchedulerAdapter> schedulerAdapters,
            Clock clock,
            io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity node
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        this.schedules = Objects.requireNonNull(schedules, "schedules");
        this.triggers = Objects.requireNonNull(triggers, "triggers");
        this.triggerRecords = Objects.requireNonNull(triggerRecords, "triggerRecords");
        this.schedulerAdapters = List.copyOf(schedulerAdapters);
        this.clock = Objects.requireNonNull(clock, "clock");
        this.node = Objects.requireNonNull(node, "node");
    }

    @Override
    public CreatedReportScheduleTrigger create(
            SecurityContext context,
            CreateReportScheduleTriggerRequest request
    ) {
        ScheduledTaskDefinition definition = definitions.listActive(context.appId()).stream()
                .filter(value -> ReportScheduledTaskHandler.TASK_CODE.equals(value.taskCode()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("report scheduled-task definition is unavailable"));
        ScheduledTaskSchedule schedule = schedules.createSchedule(new CreateScheduledTaskScheduleCommand(
                context.tenantId(), context.appId(), definition.id(), request.scheduleCode(), request.scheduleName(),
                null, ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.CRON, request.cronExpression(), null, request.timezone(), request.payload(),
                ScheduledTaskClusterPolicy.SINGLETON, ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE, 1, Duration.ofMinutes(30), io.saasforge.security.ExecutionScope.APP));
        refresh(schedule);
        return new CreatedReportScheduleTrigger(schedule.id(), schedule.nextTriggerAt());
    }

    @Override
    public UpdatedReportScheduleTrigger update(
            SecurityContext context,
            UpdateReportScheduleTriggerRequest request
    ) {
        requireApp(context, schedules.get(context.tenantId(), request.scheduledTaskScheduleId()));
        ScheduledTaskSchedule schedule = schedules.updateSchedule(new UpdateScheduledTaskScheduleCommand(
                context.tenantId(), request.scheduledTaskScheduleId(), request.scheduleName(),
                null, ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.CRON, request.cronExpression(), null, request.timezone(), request.payload(),
                ScheduledTaskClusterPolicy.SINGLETON, ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE, 1, Duration.ofMinutes(30)));
        refresh(schedule);
        return new UpdatedReportScheduleTrigger(schedule.nextTriggerAt());
    }

    @Override
    public UpdatedReportScheduleTrigger enable(SecurityContext context, Long scheduledTaskScheduleId) {
        ScheduledTaskSchedule schedule = schedules.get(context.tenantId(), scheduledTaskScheduleId);
        requireApp(context, schedule);
        ScheduledTaskSchedule enabled = refresh(schedules.enable(context.tenantId(), scheduledTaskScheduleId));
        return new UpdatedReportScheduleTrigger(enabled.nextTriggerAt());
    }

    @Override
    public UpdatedReportScheduleTrigger disable(SecurityContext context, Long scheduledTaskScheduleId) {
        ScheduledTaskSchedule schedule = schedules.get(context.tenantId(), scheduledTaskScheduleId);
        requireApp(context, schedule);
        refresh(schedules.disable(context.tenantId(), scheduledTaskScheduleId));
        return new UpdatedReportScheduleTrigger(null);
    }

    @Override
    public Long trigger(SecurityContext context, Long scheduledTaskScheduleId) {
        ScheduledTaskSchedule schedule = schedules.get(context.tenantId(), scheduledTaskScheduleId);
        requireApp(context, schedule);
        Long triggerRecordId = triggers.trigger(new TriggerScheduledTaskCommand(
                context.tenantId(), context.appId(), schedule.id(), schedule.schedulerType(),
                ScheduledTaskTriggerType.MANUAL, clock.instant(), null, node.nodeId(), java.util.UUID.randomUUID().toString(),
                new ScheduledTaskRequester(context.actor().actorType(), context.actor().actorId()),
                io.saasforge.security.ExecutionScope.APP)).triggerRecordId();
        ScheduledTaskTriggerRecord record = triggerRecords.findById(context.tenantId(), triggerRecordId)
                .orElseThrow(() -> new IllegalStateException("scheduled task trigger record is missing"));
        return executionId(record.resultSummary());
    }

    private ScheduledTaskSchedule refresh(ScheduledTaskSchedule schedule) {
        schedulerAdapters.forEach(adapter -> adapter.refresh(schedule));
        return schedule;
    }

    private static void requireApp(SecurityContext context, ScheduledTaskSchedule schedule) {
        if (!Objects.equals(context.appId(), schedule.sourceAppId())) {
            throw new IllegalStateException("scheduled task schedule is outside the application scope");
        }
    }

    private static Long executionId(Map<String, Object> summary) {
        return LongValueContract.positiveString(summary.get("executionId"), "executionId");
    }
}
