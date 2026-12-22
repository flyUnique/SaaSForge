package io.saasforge.workflow.core.graph;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record CompiledWorkflowGraph(
        String flowCode,
        int version,
        String startNodeKey,
        List<String> endNodeKeys,
        Map<String, List<WorkflowGraphEdge>> outgoingEdges,
        Map<String, List<WorkflowGraphEdge>> incomingEdges
) {

    public CompiledWorkflowGraph {
        if (flowCode == null || flowCode.isBlank()) {
            throw new IllegalArgumentException("flowCode must not be blank");
        }
        if (version < 1) {
            throw new IllegalArgumentException("version must be at least 1");
        }
        if (startNodeKey == null || startNodeKey.isBlank()) {
            throw new IllegalArgumentException("startNodeKey must not be blank");
        }
        endNodeKeys = List.copyOf(Objects.requireNonNull(endNodeKeys, "endNodeKeys must not be null"));
        if (endNodeKeys.isEmpty()) {
            throw new IllegalArgumentException("endNodeKeys must not be empty");
        }
        outgoingEdges = copyEdgeMap(outgoingEdges, "outgoingEdges");
        incomingEdges = copyEdgeMap(incomingEdges, "incomingEdges");
    }

    public List<WorkflowGraphEdge> outgoingEdges(String nodeKey) {
        return outgoingEdges.getOrDefault(nodeKey, List.of());
    }

    public List<WorkflowGraphEdge> incomingEdges(String nodeKey) {
        return incomingEdges.getOrDefault(nodeKey, List.of());
    }

    private static Map<String, List<WorkflowGraphEdge>> copyEdgeMap(
            Map<String, List<WorkflowGraphEdge>> value,
            String name
    ) {
        Objects.requireNonNull(value, name + " must not be null");
        return value.entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        entry -> List.copyOf(entry.getValue())
                ));
    }
}
