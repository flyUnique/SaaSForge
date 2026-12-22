package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.CompiledWorkflowCondition;
import io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec;
import io.saasforge.workflow.core.condition.WorkflowConditionValues;
import io.saasforge.workflow.core.graph.CompiledWorkflowGraph;
import io.saasforge.workflow.core.graph.WorkflowCompiledExecutionSnapshot;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Template-aware agreement and ordering only; no compilation or current capability lookups. */
final class WorkflowPublishedGraphRestorer {
    CompiledWorkflowGraph restore(WorkflowTemplate template, WorkflowCompiledExecutionSnapshot snapshot) {
        Set<String> actualNodes = new LinkedHashSet<>();
        List<String> starts = new ArrayList<>();
        List<String> ends = new ArrayList<>();
        Set<String> conditions = new HashSet<>();
        for (WorkflowNodeTemplate node : template.nodes()) {
            require(actualNodes.add(node.nodeKey()));
            if (node.nodeType() == WorkflowNodeType.START) { starts.add(node.nodeKey()); }
            if (node.nodeType() == WorkflowNodeType.END) { ends.add(node.nodeKey()); }
            if (node.nodeType() == WorkflowNodeType.CONDITION || node.nodeType() == WorkflowNodeType.LOOP) {
                conditions.add(node.nodeKey());
                CompiledWorkflowCondition condition = snapshot.conditions().get(node.nodeKey());
                require(isNative(node) && condition instanceof CompiledWorkflowCondition.Native);
            }
        }
        require(starts.size() == 1 && starts.getFirst().equals(snapshot.startNodeKey()));
        require(!ends.isEmpty() && new HashSet<>(ends).equals(new HashSet<>(snapshot.endNodeKeys())));
        require(conditions.equals(snapshot.conditions().keySet()));

        Set<String> wireNodes = new HashSet<>(snapshot.endNodeKeys());
        wireNodes.add(snapshot.startNodeKey());
        Map<String, WorkflowGraphEdge> decodedEdges = new LinkedHashMap<>();
        for (WorkflowGraphEdge edge : snapshot.edges()) {
            wireNodes.add(edge.sourceNodeKey());
            wireNodes.add(edge.targetNodeKey());
            require(decodedEdges.putIfAbsent(edge.edgeKey(), edge) == null);
        }
        require(actualNodes.equals(wireNodes));

        Map<String, List<WorkflowGraphEdge>> outgoing = new LinkedHashMap<>();
        Map<String, List<WorkflowGraphEdge>> incoming = new LinkedHashMap<>();
        actualNodes.forEach(key -> { outgoing.put(key, new ArrayList<>()); incoming.put(key, new ArrayList<>()); });
        Set<String> actualEdges = new HashSet<>();
        for (WorkflowGraphEdge author : template.graphDefinition().edges()) {
            require(actualEdges.add(author.edgeKey()));
            WorkflowGraphEdge decoded = decodedEdges.get(author.edgeKey());
            require(decoded != null && author.sourceNodeKey().equals(decoded.sourceNodeKey())
                    && author.sourcePort().equals(decoded.sourcePort()) && author.targetNodeKey().equals(decoded.targetNodeKey()));
            require(actualNodes.contains(decoded.sourceNodeKey()) && actualNodes.contains(decoded.targetNodeKey()));
            // The authoring digest authenticates this list order, while decoded objects retain compiled semantics.
            outgoing.get(decoded.sourceNodeKey()).add(decoded);
            incoming.get(decoded.targetNodeKey()).add(decoded);
        }
        require(actualEdges.equals(decodedEdges.keySet()));
        return new CompiledWorkflowGraph(template.flowCode(), template.version(), snapshot.startNodeKey(), ends, outgoing, incoming);
    }

    static boolean isNative(WorkflowNodeTemplate node) {
        if (!WorkflowConditionConfigCodec.hasSchemaVersion(node)) { return false; }
        Object marker = ((Map<?, ?>) node.config().get("condition")).get("schemaVersion");
        try {
            require(WorkflowConditionValues.integer32(marker) == 1);
        } catch (IllegalArgumentException | ArithmeticException invalidMarker) {
            throw WorkflowRuntimeException.templateReleaseInvalid();
        }
        return true;
    }

    private static void require(boolean valid) {
        if (!valid) { throw WorkflowRuntimeException.templateReleaseInvalid(); }
    }
}
