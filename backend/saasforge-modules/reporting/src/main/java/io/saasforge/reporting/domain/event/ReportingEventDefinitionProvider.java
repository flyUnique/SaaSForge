package io.saasforge.reporting.domain.event;

import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ReportingEventDefinitionProvider implements EventDefinitionProvider {

    private static final String SOURCE_MODULE = "reporting";

    @Override
    public String sourceModule() {
        return SOURCE_MODULE;
    }

    @Override
    public String providerId() {
        return "reporting-events";
    }

    @Override
    public Collection<EventDefinition> definitions() {
        return List.of(
                definition("report.execution.succeeded", "Report execution succeeded", "report_execution",
                        List.of("REPORT_EXECUTION_REQUESTER", "REPORT_SCHEDULE_RECIPIENTS")),
                definition("report.execution.failed", "Report execution failed", "report_execution",
                        List.of("REPORT_EXECUTION_REQUESTER", "REPORT_SCHEDULE_RECIPIENTS")),
                definition("report.export.succeeded", "Report export succeeded", "report_export",
                        List.of("REPORT_EXECUTION_REQUESTER")),
                definition("report.export.failed", "Report export failed", "report_export",
                        List.of("REPORT_EXECUTION_REQUESTER")),
                definition("report.share.created", "Report share created", "resource_share_link",
                        List.of("REPORT_SHARE_CREATOR")),
                definition("report.schedule.disabled", "Report schedule disabled", "report_schedule",
                        List.of("REPORT_SCHEDULE_RECIPIENTS"))
        );
    }

    private static EventDefinition definition(
            String eventType,
            String displayName,
            String aggregateType,
            List<String> strategies
    ) {
        return new EventDefinition(eventType, displayName, displayName, SOURCE_MODULE, aggregateType, 1,
                true, fields(), strategies, Map.of());
    }

    private static Map<String, EventFieldDefinition> fields() {
        LinkedHashMap<String, EventFieldDefinition> fields = new LinkedHashMap<>();
        fields.put("reportDefinitionId", field("reportDefinitionId", EventFieldType.LONG_ID));
        fields.put("reportCode", field("reportCode", EventFieldType.STRING));
        fields.put("reportName", field("reportName", EventFieldType.STRING));
        fields.put("reportVersionId", field("reportVersionId", EventFieldType.LONG_ID));
        fields.put("executionId", field("executionId", EventFieldType.LONG_ID));
        fields.put("snapshotId", field("snapshotId", EventFieldType.LONG_ID));
        fields.put("exportId", field("exportId", EventFieldType.LONG_ID));
        fields.put("shareId", field("shareId", EventFieldType.LONG_ID));
        fields.put("status", field("status", EventFieldType.STRING));
        fields.put("errorCode", field("errorCode", EventFieldType.STRING));
        fields.put("traceId", field("traceId", EventFieldType.STRING));
        fields.put("createdBy", field("createdBy", EventFieldType.LONG_ID));
        fields.put("executionPrincipalId", field("executionPrincipalId", EventFieldType.LONG_ID));
        return Map.copyOf(fields);
    }

    private static EventFieldDefinition field(String name, EventFieldType type) {
        return new EventFieldDefinition(name, type, false, true, true, false, name);
    }
}
