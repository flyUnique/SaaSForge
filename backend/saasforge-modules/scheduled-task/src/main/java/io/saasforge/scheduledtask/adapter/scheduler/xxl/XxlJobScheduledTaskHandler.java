package io.saasforge.scheduledtask.adapter.scheduler.xxl;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskRequester;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.core.service.TriggerScheduledTaskCommand;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import com.xxl.job.core.context.XxlJobHelper;
import com.xxl.job.core.handler.annotation.XxlJob;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

public final class XxlJobScheduledTaskHandler {

    public static final String HANDLER_NAME = "saasforgeScheduledTaskHandler";

    private final ScheduledTaskScheduleRepository schedules;
    private final ScheduledTaskTriggerOrchestrator orchestrator;
    private final ScheduledTaskNodeIdentity nodeIdentity;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public XxlJobScheduledTaskHandler(
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskTriggerOrchestrator orchestrator,
            ScheduledTaskNodeIdentity nodeIdentity,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        this.schedules = Objects.requireNonNull(schedules, "schedules must not be null");
        this.orchestrator = Objects.requireNonNull(orchestrator, "orchestrator must not be null");
        this.nodeIdentity = Objects.requireNonNull(nodeIdentity, "nodeIdentity must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @XxlJob(HANDLER_NAME)
    public void execute() {
        Result result = handle(XxlJobHelper.getJobParam());
        if (result.success()) {
            XxlJobHelper.handleSuccess(result.message());
        } else {
            XxlJobHelper.handleFail(result.message());
        }
    }

    public Result handle(String rawParam) {
        try {
            Long scheduleId = parseScheduleId(rawParam);
            ScheduledTaskSchedule schedule = schedules.findById(scheduleId)
                    .orElseThrow(() -> new IllegalArgumentException("scheduled task schedule not found"));
            if (schedule.schedulerType() != ScheduledTaskSchedulerType.XXL_JOB) {
                return Result.failure("scheduled task schedule is not configured for XXL_JOB");
            }
            if (schedule.status() != ScheduledTaskScheduleStatus.ENABLED) {
                return Result.failure("scheduled task schedule is disabled");
            }
            orchestrator.trigger(new TriggerScheduledTaskCommand(schedule.tenantId(),
                schedule.sourceAppId(),
                schedule.id(),
                ScheduledTaskSchedulerType.XXL_JOB,
                schedule.triggerType(),
                clock.instant().truncatedTo(ChronoUnit.SECONDS),
                null,
                nodeIdentity.nodeId(),
                fireInstanceKey(schedule),
                ScheduledTaskRequester.system(),
                schedule.executionScope()));
            return Result.success("scheduled task triggered");
        } catch (IllegalArgumentException exception) {
            return Result.failure(exception.getMessage());
        } catch (Exception exception) {
            return Result.failure("scheduled task trigger failed");
        }
    }

    private Long parseScheduleId(String rawParam) {
        if (rawParam == null || rawParam.isBlank()) {
            throw new IllegalArgumentException("scheduleId is required");
        }
        String value = rawParam.trim();
        if (value.matches("[0-9]+")) {
            return Long.parseLong(value);
        }
        try {
            JsonNode root = objectMapper.readTree(value);
            if (root == null || !root.isObject() || root.size() != 1 || !root.path("scheduleId").isTextual()) {
                throw new IllegalArgumentException("scheduleId is required");
            }
            String scheduleId = root.path("scheduleId").textValue();
            if (scheduleId == null || !scheduleId.matches("[0-9]+")) {
                throw new IllegalArgumentException("scheduleId is required");
            }
            return Long.parseLong(scheduleId);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("scheduleId is required");
        }
    }

    private String fireInstanceKey(ScheduledTaskSchedule schedule) {
        return schedule.clusterPolicy() == ScheduledTaskClusterPolicy.BROADCAST
                ? nodeIdentity.nodeId()
                : "SINGLETON";
    }

    public record Result(boolean success, String message) {

        public static Result success(String message) {
            return new Result(true, message);
        }

        public static Result failure(String message) {
            return new Result(false, message);
        }
    }
}
