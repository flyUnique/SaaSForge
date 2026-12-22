package io.saasforge.reporting.application.renderer;

import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.reporting.domain.renderer.ReportRendererCapability;
import io.saasforge.reporting.domain.renderer.ReportRendererDefinition;

import java.util.List;
import java.util.Set;

public final class BuiltInReportRendererContributor implements ReportRendererContributor {

    private static final ReportRendererDefinition OPERATION_SUMMARY_V1 = new ReportRendererDefinition(
            "operation_summary",
            "v1",
            "Operation summary",
            "Presents report scalar and table slots as an operation summary.",
            List.of(),
            List.of(),
            Set.of(ReportRendererCapability.SCREEN),
            JsonNodeFactory.instance.objectNode(),
            JsonNodeFactory.instance.objectNode()
    );

    private static final ReportRendererDefinition OPERATION_SUMMARY_V2 = new ReportRendererDefinition(
            "operation_summary",
            "v2",
            "Operation summary",
            "Presents report scalar and table slots as an operation summary.",
            List.of(),
            List.of(),
            Set.of(ReportRendererCapability.SCREEN, ReportRendererCapability.PRINT),
            operationSummaryV2Schema(),
            operationSummaryV2DefaultConfig()
    );

    @Override
    public List<ReportRendererDefinition> definitions() {
        return List.of(OPERATION_SUMMARY_V1, OPERATION_SUMMARY_V2);
    }

    private static ObjectNode operationSummaryV2Schema() {
        JsonNodeFactory nodes = JsonNodeFactory.instance;
        ObjectNode properties = nodes.objectNode();
        properties.set("title", nodes.objectNode().put("type", "string"));
        properties.set("density", nodes.objectNode()
                .put("type", "string")
                .set("enum", nodes.arrayNode().add("COMPACT").add("COMFORTABLE")));
        properties.set("showSlotTitles", nodes.objectNode().put("type", "boolean"));
        properties.set("emptyText", nodes.objectNode().put("type", "string"));
        properties.set("tablePageSize", nodes.objectNode().put("type", "integer"));

        ObjectNode schema = nodes.objectNode();
        schema.put("type", "object");
        schema.set("required", nodes.arrayNode()
                .add("density")
                .add("showSlotTitles")
                .add("emptyText")
                .add("tablePageSize"));
        schema.put("additionalProperties", false);
        schema.set("properties", properties);
        return schema;
    }

    private static ObjectNode operationSummaryV2DefaultConfig() {
        return JsonNodeFactory.instance.objectNode()
                .put("density", "COMFORTABLE")
                .put("showSlotTitles", true)
                .put("emptyText", "暂无数据")
                .put("tablePageSize", 20);
    }
}
