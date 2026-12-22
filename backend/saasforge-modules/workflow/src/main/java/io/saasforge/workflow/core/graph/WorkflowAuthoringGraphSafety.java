package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.WorkflowConditionMode;
import io.saasforge.workflow.core.condition.WorkflowConditionValues;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** Structural guard for incomplete designer snapshots. */
public final class WorkflowAuthoringGraphSafety {
    private WorkflowAuthoringGraphSafety() {
    }

    public static Optional<WorkflowAuthoringGraphView> inspect(
            WorkflowTemplate snapshot,
            WorkflowTemplateContentHasher hasher
    ) {
        try {
            Objects.requireNonNull(snapshot, "snapshot must not be null");
            Objects.requireNonNull(hasher, "hasher must not be null");
            WorkflowDataContractTransfer.admit(snapshot, hasher);
            if (snapshot.flowMode() != WorkflowFlowMode.GRAPH) {
                return Optional.empty();
            }
            Map<String, WorkflowNodeTemplate> nodesByKey = WorkflowGraphStructure.indexNodes(snapshot.nodes());
            String startNodeKey = WorkflowGraphStructure.requireExactlyOneNodeType(snapshot.nodes(), WorkflowNodeType.START);
            List<String> endNodeKeys = snapshot.nodes().stream()
                    .filter(node -> node.nodeType() == WorkflowNodeType.END)
                    .map(WorkflowNodeTemplate::nodeKey)
                    .toList();
            if (!nativeConditionParentsAreSafe(snapshot.nodes())) {
                return Optional.empty();
            }
            WorkflowGraphStructure.requireEdgesReferenceExistingNodes(snapshot.graphDefinition().edges(), nodesByKey);
            Map<String, List<WorkflowGraphEdge>> outgoing = WorkflowGraphStructure.edgesBySource(
                    snapshot.graphDefinition().edges(),
                    nodesByKey.keySet()
            );
            Map<String, List<WorkflowGraphEdge>> incoming = WorkflowGraphStructure.edgesByTarget(
                    snapshot.graphDefinition().edges(),
                    nodesByKey.keySet()
            );
            if (containsPlainCycle(outgoing, nodesByKey)) {
                return Optional.empty();
            }
            return Optional.of(new WorkflowAuthoringGraphView(
                    WorkflowDataContractOwner.from(snapshot),
                    hasher.authoringDigest(snapshot),
                    startNodeKey,
                    endNodeKeys,
                    nodesByKey,
                    outgoing,
                    incoming
            ));
        } catch (RuntimeException exception) {
            return Optional.empty();
        }
    }

    static List<String> uniquelyIdentifiableNativeConditionKeys(WorkflowTemplate snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        Set<String> allKeys = new HashSet<>();
        for (WorkflowNodeTemplate node : snapshot.nodes()) {
            try {
                WorkflowDataContractSources.requireKey(node.nodeKey());
            } catch (RuntimeException exception) {
                continue;
            }
            if (!allKeys.add(node.nodeKey())) {
                return List.of();
            }
        }
        Set<String> nativeKeys = new TreeSet<>();
        for (WorkflowNodeTemplate node : snapshot.nodes()) {
            if (!isNativeCondition(node)) {
                continue;
            }
            try {
                WorkflowDataContractSources.requireKey(node.nodeKey());
                nativeKeys.add(node.nodeKey());
            } catch (RuntimeException ignored) {
                // An unsafe identity is not independently actionable for authoring diagnostics.
            }
        }
        return List.copyOf(nativeKeys);
    }

    static boolean isNativeCondition(WorkflowNodeTemplate node) {
        return node.nodeType() == WorkflowNodeType.CONDITION
                && node.config().get("condition") instanceof Map<?, ?> condition
                && condition.containsKey("schemaVersion");
    }

    private static boolean nativeConditionParentsAreSafe(List<WorkflowNodeTemplate> nodes) {
        for (WorkflowNodeTemplate node : nodes) {
            if (!isNativeCondition(node)) {
                continue;
            }
            Map<?, ?> condition = (Map<?, ?>) node.config().get("condition");
            try {
                if (WorkflowConditionValues.integer(condition.get("schemaVersion")) != 1) {
                    return false;
                }
                WorkflowConditionMode.valueOf((String) condition.get("mode"));
            } catch (RuntimeException exception) {
                return false;
            }
        }
        return true;
    }

    private static boolean containsPlainCycle(
            Map<String, List<WorkflowGraphEdge>> outgoing,
            Map<String, WorkflowNodeTemplate> nodesByKey
    ) {
        Set<String> visited = new HashSet<>();
        Set<String> visiting = new LinkedHashSet<>();
        for (String nodeKey : nodesByKey.keySet()) {
            if (detectCycle(nodeKey, outgoing, nodesByKey, visiting, visited)) {
                return true;
            }
        }
        return false;
    }

    private static boolean detectCycle(
            String nodeKey,
            Map<String, List<WorkflowGraphEdge>> outgoing,
            Map<String, WorkflowNodeTemplate> nodesByKey,
            Set<String> visiting,
            Set<String> visited
    ) {
        if (visited.contains(nodeKey)) {
            return false;
        }
        if (!visiting.add(nodeKey)) {
            return true;
        }
        for (WorkflowGraphEdge edge : outgoing.getOrDefault(nodeKey, List.of())) {
            WorkflowNodeTemplate target = nodesByKey.get(edge.targetNodeKey());
            if (target == null) {
                return true;
            }
            if (target.nodeType() == WorkflowNodeType.LOOP) {
                continue;
            }
            if (detectCycle(edge.targetNodeKey(), outgoing, nodesByKey, visiting, visited)) {
                return true;
            }
        }
        visiting.remove(nodeKey);
        visited.add(nodeKey);
        return false;
    }

    static Set<String> reachableWithoutLoopExpansion(WorkflowAuthoringGraphView view) {
        Set<String> reachable = new LinkedHashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.addLast(view.startNodeKey());
        while (!queue.isEmpty()) {
            String nodeKey = queue.removeFirst();
            if (!reachable.add(nodeKey)) {
                continue;
            }
            WorkflowNodeTemplate node = view.nodesByKey().get(nodeKey);
            if (node.nodeType() == WorkflowNodeType.LOOP) {
                continue;
            }
            for (WorkflowGraphEdge edge : view.outgoingEdges(nodeKey)) {
                queue.addLast(edge.targetNodeKey());
            }
        }
        return Set.copyOf(reachable);
    }

    static Set<String> reachableWithLoopExpansion(WorkflowAuthoringGraphView view) {
        Set<String> reachable = new LinkedHashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.addLast(view.startNodeKey());
        while (!queue.isEmpty()) {
            String nodeKey = queue.removeFirst();
            if (!reachable.add(nodeKey)) {
                continue;
            }
            for (WorkflowGraphEdge edge : view.outgoingEdges(nodeKey)) {
                queue.addLast(edge.targetNodeKey());
            }
        }
        return Set.copyOf(reachable);
    }

    static Set<String> ports(String nodeKey, WorkflowAuthoringGraphView view) {
        Set<String> ports = new LinkedHashSet<>();
        for (WorkflowGraphEdge edge : view.outgoingEdges(nodeKey)) {
            ports.add(edge.sourcePort());
        }
        return Set.copyOf(ports);
    }
}
