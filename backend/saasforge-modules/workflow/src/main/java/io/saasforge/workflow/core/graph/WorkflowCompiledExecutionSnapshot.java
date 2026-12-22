package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.condition.CompiledWorkflowCondition;
import java.util.List;
import java.util.Map;

/** Self-contained execution facts; template node/type equality requires the template-aware loader. */
public record WorkflowCompiledExecutionSnapshot(
        String graphDigest, String startNodeKey, List<String> endNodeKeys, List<WorkflowGraphEdge> edges,
        Map<String, CompiledWorkflowCondition> conditions, Map<String, WorkflowEdgeInputMapping> edgeInputMappings,
        String authoringDigest
) {
    public WorkflowCompiledExecutionSnapshot {
        endNodeKeys = List.copyOf(endNodeKeys);
        edges = List.copyOf(edges);
        conditions = Map.copyOf(conditions);
        edgeInputMappings = Map.copyOf(edgeInputMappings);
    }
}
