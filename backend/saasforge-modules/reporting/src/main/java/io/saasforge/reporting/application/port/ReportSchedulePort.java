package io.saasforge.reporting.application.port;

import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Map;

public interface ReportSchedulePort {
    CreatedReportScheduleTrigger create(SecurityContext context, CreateReportScheduleTriggerRequest request);
    UpdatedReportScheduleTrigger update(SecurityContext context, UpdateReportScheduleTriggerRequest request);
    UpdatedReportScheduleTrigger enable(SecurityContext context, Long scheduledTaskScheduleId);
    UpdatedReportScheduleTrigger disable(SecurityContext context, Long scheduledTaskScheduleId);
    Long trigger(SecurityContext context, Long scheduledTaskScheduleId);

    record CreateReportScheduleTriggerRequest(
            Long reportDefinitionId,
            String sourceAppCode,
            String scheduleCode,
            String scheduleName,
            String cronExpression,
            String timezone,
            Map<String, Object> payload
    ) { }

    record UpdateReportScheduleTriggerRequest(
            Long scheduledTaskScheduleId,
            String scheduleName,
            String cronExpression,
            String timezone,
            Map<String, Object> payload
    ) { }

    record CreatedReportScheduleTrigger(Long scheduledTaskScheduleId, Instant nextTriggerAt) { }

    record UpdatedReportScheduleTrigger(Instant nextTriggerAt) { }
}
