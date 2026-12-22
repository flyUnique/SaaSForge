package io.saasforge.workflow.core.graph;

import io.saasforge.common.json.JsonValues;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowGraphDefinition(
        List<WorkflowGraphEdge> edges,
        Map<String, Object> limits,
        Map<String, Object> designerPayload
) {

    public static WorkflowGraphDefinition empty() {
        return new WorkflowGraphDefinition(List.of(), Map.of(), Map.of());
    }

    public WorkflowGraphDefinition {
        edges = List.copyOf(Objects.requireNonNull(edges, "edges must not be null"));
        limits = JsonValues.immutableMap(limits, "limits");
        designerPayload = JsonValues.immutableMap(designerPayload, "designerPayload");
    }
}
