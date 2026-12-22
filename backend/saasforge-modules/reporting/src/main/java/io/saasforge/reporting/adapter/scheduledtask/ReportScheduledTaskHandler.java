package io.saasforge.reporting.adapter.scheduledtask;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.reporting.application.schedule.ReportScheduledExecutionService;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDirectResult;
import io.saasforge.scheduledtask.core.service.ScheduledTaskExecutionContext;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.security.PrincipalType;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ReportScheduledTaskHandler implements ScheduledTaskHandler {

    public static final String HANDLER_KEY = "REPORT_SCHEDULED_EXECUTION";
    public static final String TASK_CODE = "report-scheduled-execution";

    private final ReportScheduledExecutionService service;

    public ReportScheduledTaskHandler(ReportScheduledExecutionService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public String handlerKey() {
        return HANDLER_KEY;
    }

    @Override
    public ScheduledTaskDefinitionDescriptor definition() {
        return new ScheduledTaskDefinitionDescriptor(
                TASK_CODE,
                "Report scheduled execution",
                ScheduledTaskSource.CODE_REGISTERED,
                HANDLER_KEY,
                ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.CRON,
                "0 0 0 * * *",
                null,
                "UTC",
                Map.of(),
                Map.of(),
                true);
    }

    @Override
    public boolean autoCreateDefaultSchedule() {
        return false;
    }

    @Override
    public Set<ScheduledTaskExecutionMode> supportedExecutionModes() {
        return Set.of(ScheduledTaskExecutionMode.DIRECT);
    }

    @Override
    public int defaultMaxAttempts() {
        return 1;
    }

    @Override
    public Duration defaultTimeout() {
        return Duration.ofMinutes(30);
    }

    @Override
    public ScheduledTaskDirectResult executeDirect(ScheduledTaskExecutionContext context) {
        Map<String, Object> payload = context.payload();
        ReportExecution execution = service.execute(new ReportScheduledExecutionService.ScheduledTrigger(
                longValue(payload, "reportScheduleId"),
                longValue(payload, "reportDefinitionId"),
                textValue(payload, "reportCode"),
                context.schedule().tenantId(),
                context.schedule().sourceAppId(),
                textValue(payload, "sourceAppCode"),
                context.triggerRecordId(),
                context.scheduledFireAt(),
                context.schedule().nextTriggerAt(),
                context.requester().actorType() != PrincipalType.SYSTEM));
        return new ScheduledTaskDirectResult(Map.of("executionId", execution.id().toString()));
    }

    private static Long longValue(Map<String, Object> payload, String key) {
        return LongValueContract.positiveString(payload.get(key), key);
    }

    private static String textValue(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        throw new IllegalArgumentException(key + " is required");
    }
}
