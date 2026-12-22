package io.saasforge.reporting.domain.schedule;

import tools.jackson.databind.JsonNode;

import java.time.Instant;

public record ReportSchedule(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long reportDefinitionId,
        String reportCode,
        Long reportVersionId,
        SelectionMode selectionMode,
        Long routeBindingId,
        Long scheduledTaskScheduleId,
        String scheduleName,
        String timezone,
        String cronExpression,
        JsonNode parameters,
        Long executionPrincipalId,
        JsonNode notificationPolicy,
        JsonNode sharePolicy,
        ReportScheduleStatus status,
        Long lastExecutionId,
        Long lastSnapshotId,
        Instant lastTriggerAt,
        Instant nextTriggerAt,
        Long createdBy,
        Long updatedBy,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo
) {
    public ReportSchedule {
        java.util.Objects.requireNonNull(selectionMode,"selectionMode");
        if(selectionMode==SelectionMode.FOLLOW && (reportVersionId!=null || routeBindingId!=null)) throw new IllegalArgumentException("FOLLOW cannot store a fixed reference");
        if(selectionMode==SelectionMode.FIXED && (reportVersionId==null || reportVersionId<=0 || routeBindingId==null || routeBindingId<=0)) throw new IllegalArgumentException("FIXED requires a real route binding and version");
    }

    public enum SelectionMode {
        FIXED,
        FOLLOW
    }
}
