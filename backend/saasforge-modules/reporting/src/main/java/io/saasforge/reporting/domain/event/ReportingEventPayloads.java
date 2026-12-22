package io.saasforge.reporting.domain.event;

import io.saasforge.reporting.application.port.ReportingNotificationEvent;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.reporting.domain.share.ReportSnapshotShareStatus;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ReportingEventPayloads {

    private ReportingEventPayloads() {
    }

    public static ReportingNotificationEvent executionSucceeded(ReportExecution execution, Long snapshotId, String traceId) {
        return execution("report.execution.succeeded", execution, snapshotId, null, traceId);
    }

    public static ReportingNotificationEvent executionFailed(ReportExecution execution, String errorCode, String traceId) {
        return execution("report.execution.failed", execution, null, errorCode, traceId);
    }

    public static ReportingNotificationEvent exportSucceeded(ReportExport export, String traceId) {
        return export("report.export.succeeded", export, null, traceId);
    }

    public static ReportingNotificationEvent exportFailed(ReportExport export, String errorCode, String traceId) {
        return export("report.export.failed", export, errorCode, traceId);
    }

    public static ReportingNotificationEvent shareCreated(
            Long shareId,
            Long snapshotId,
            Long reportDefinitionId,
            Long reportVersionId,
            ReportSnapshotShareStatus status,
            Long createdBy,
            String traceId
    ) {
        LinkedHashMap<String, Object> payload = common(traceId);
        put(payload, "reportDefinitionId", reportDefinitionId);
        put(payload, "reportVersionId", reportVersionId);
        put(payload, "snapshotId", snapshotId);
        put(payload, "shareId", shareId);
        put(payload, "status", status.name());
        put(payload, "createdBy", createdBy);
        return event("report.share.created", "resource_share_link", shareId, payload);
    }

    public static ReportingNotificationEvent scheduleDisabled(ReportSchedule schedule, String errorCode, String traceId) {
        LinkedHashMap<String, Object> payload = common(traceId);
        put(payload, "reportDefinitionId", schedule.reportDefinitionId());
        put(payload, "reportCode", schedule.reportCode());
        put(payload, "reportVersionId", schedule.reportVersionId());
        put(payload, "status", schedule.status().name());
        put(payload, "errorCode", errorCode);
        put(payload, "createdBy", schedule.createdBy());
        put(payload, "executionPrincipalId", schedule.executionPrincipalId());
        return event("report.schedule.disabled", "report_schedule", schedule.id(), payload);
    }

    private static ReportingNotificationEvent execution(String type, ReportExecution execution, Long snapshotId,
                                                         String errorCode, String traceId) {
        LinkedHashMap<String, Object> payload = common(traceId);
        put(payload, "reportDefinitionId", execution.reportDefinitionId());
        put(payload, "reportVersionId", execution.reportVersionId());
        put(payload, "executionId", execution.id());
        put(payload, "snapshotId", snapshotId);
        put(payload, "status", errorCode == null ? "SUCCEEDED" : "FAILED");
        put(payload, "errorCode", errorCode);
        put(payload, "createdBy", execution.requestedBy());
        put(payload, "executionPrincipalId", execution.executionPrincipalId());
        return event(type, "report_execution", execution.id(), payload);
    }

    private static ReportingNotificationEvent export(String type, ReportExport export, String errorCode, String traceId) {
        LinkedHashMap<String, Object> payload = common(traceId);
        put(payload, "snapshotId", export.snapshotId());
        put(payload, "exportId", export.id());
        put(payload, "status", errorCode == null ? "SUCCEEDED" : "FAILED");
        put(payload, "errorCode", errorCode);
        put(payload, "createdBy", export.requestedBy());
        return event(type, "report_export", export.id(), payload);
    }

    private static LinkedHashMap<String, Object> common(String traceId) {
        LinkedHashMap<String, Object> payload = new LinkedHashMap<>();
        put(payload, "traceId", traceId);
        return payload;
    }

    private static ReportingNotificationEvent event(String type, String aggregateType, Long aggregateId,
                                                     Map<String, Object> payload) {
        return new ReportingNotificationEvent(type, aggregateType, aggregateId.toString(), payload);
    }

    private static void put(Map<String, Object> payload, String field, Object value) {
        if (value != null) {
            payload.put(field, value);
        }
    }
}
