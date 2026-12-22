package io.saasforge.reporting.application.schedule;

import tools.jackson.databind.JsonNode;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.schedule.ReportSchedule;

import java.util.Map;

public record UpdateReportScheduleCommand(Long reportDefinitionId, Long scheduleId, Long reportVersionId, String scheduleName,
                                          String cronExpression, String timezone, Map<String, ReportScalar> parameters,
                                          JsonNode notificationPolicy, JsonNode sharePolicy, boolean enabled,
                                          ReportSchedule.SelectionMode selectionMode) {
    public UpdateReportScheduleCommand(
            Long reportDefinitionId,
            Long scheduleId,
            Long reportVersionId,
            String scheduleName,
            String cronExpression,
            String timezone,
            Map<String, ReportScalar> parameters,
            JsonNode notificationPolicy,
            JsonNode sharePolicy,
            boolean enabled
    ) {
        this(reportDefinitionId, scheduleId, reportVersionId, scheduleName, cronExpression, timezone,
                parameters, notificationPolicy, sharePolicy, enabled,
                ReportSchedule.SelectionMode.FIXED);
    }
}
