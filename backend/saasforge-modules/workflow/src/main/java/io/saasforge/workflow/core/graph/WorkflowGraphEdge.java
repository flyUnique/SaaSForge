package io.saasforge.workflow.core.graph;

import io.saasforge.common.json.JsonValues;

import java.util.Map;

public record WorkflowGraphEdge(
        String edgeKey,
        String sourceNodeKey,
        String sourcePort,
        String targetNodeKey,
        Map<String, Object> inputMapping
) {

    public WorkflowGraphEdge {
        if (edgeKey == null || edgeKey.isBlank()) {
            throw new IllegalArgumentException("edgeKey must not be blank");
        }
        if (sourceNodeKey == null || sourceNodeKey.isBlank()) {
            throw new IllegalArgumentException("sourceNodeKey must not be blank");
        }
        if (sourcePort == null || sourcePort.isBlank()) {
            throw new IllegalArgumentException("sourcePort must not be blank");
        }
        if (targetNodeKey == null || targetNodeKey.isBlank()) {
            throw new IllegalArgumentException("targetNodeKey must not be blank");
        }
        inputMapping = JsonValues.immutableMap(inputMapping, "inputMapping");
    }
}
