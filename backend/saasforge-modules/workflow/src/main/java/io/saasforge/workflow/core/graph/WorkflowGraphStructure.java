package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.runtime.WorkflowApprovalConfig;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static io.saasforge.workflow.core.graph.WorkflowGraphDiagnostic.Kind;

final class WorkflowGraphStructure {

    private final WorkflowLoopReducerRegistry loopReducerRegistry;

    WorkflowGraphStructure(WorkflowLoopReducerRegistry loopReducerRegistry) {
        this.loopReducerRegistry = Objects.requireNonNull(
                loopReducerRegistry,
                "loopReducerRegistry must not be null"
        );
    }

    CompiledWorkflowGraph compile(WorkflowTemplate template) {
        WorkflowTemplate requiredTemplate = Objects.requireNonNull(template, "template must not be null");
        if (requiredTemplate.flowMode() != WorkflowFlowMode.GRAPH) {
            throw invalid("Only GRAPH workflow templates can be graph-compiled", Kind.FLOW_MODE_INVALID, null, null);
        }
        Map<String, WorkflowNodeTemplate> nodesByKey = indexNodes(requiredTemplate.nodes());
        rejectDisabledNodeTypes(requiredTemplate.nodes());
        requireLoopConfig(requiredTemplate.nodes());
        String startNodeKey = requireExactlyOneNodeType(requiredTemplate.nodes(), WorkflowNodeType.START);
        List<String> endNodeKeys = requireAtLeastOneNodeType(requiredTemplate.nodes(), WorkflowNodeType.END);
        List<WorkflowGraphEdge> edges = requiredTemplate.graphDefinition().edges();
        requireEdgesReferenceExistingNodes(edges, nodesByKey);
        Map<String, List<WorkflowGraphEdge>> outgoing = edgesBySource(edges, nodesByKey.keySet());
        Map<String, List<WorkflowGraphEdge>> incoming = edgesByTarget(edges, nodesByKey.keySet());
        requireJoinConfig(incoming, nodesByKey);
        requireApprovalConfig(outgoing, nodesByKey);
        requireLoopPorts(outgoing, nodesByKey);
        requireNoNonJoinMultipleIncomingEdges(incoming, nodesByKey);
        requireAllNodesReachable(outgoing, startNodeKey, requiredTemplate.nodes().stream()
                .map(WorkflowNodeTemplate::nodeKey).collect(Collectors.toCollection(LinkedHashSet::new)));
        requireNoPlainCycles(outgoing, startNodeKey, nodesByKey);
        return new CompiledWorkflowGraph(
                requiredTemplate.flowCode(),
                requiredTemplate.version(),
                startNodeKey,
                endNodeKeys,
                outgoing,
                incoming
        );
    }

    static Map<String, WorkflowNodeTemplate> indexNodes(List<WorkflowNodeTemplate> nodes) {
        if (nodes.isEmpty()) {
            throw invalid("GRAPH workflow template must contain nodes", Kind.NODES_EMPTY, null, null);
        }
        Map<String, WorkflowNodeTemplate> nodesByKey = new LinkedHashMap<>();
        for (WorkflowNodeTemplate node : nodes) {
            if (nodesByKey.putIfAbsent(node.nodeKey(), node) != null) {
                throw invalid("GRAPH workflow node keys must be unique", Kind.NODE_KEY_DUPLICATE, node.nodeKey(), null);
            }
        }
        return Map.copyOf(nodesByKey);
    }

    private static void rejectDisabledNodeTypes(List<WorkflowNodeTemplate> nodes) {
        for (WorkflowNodeTemplate node : nodes) {
            if (node.nodeType() == WorkflowNodeType.SUB_WORKFLOW) {
                throw invalid("SUB_WORKFLOW is not enabled", Kind.NODE_TYPE_DISABLED, node.nodeKey(), null);
            }
        }
    }

    private void requireLoopConfig(List<WorkflowNodeTemplate> nodes) {
        for (WorkflowNodeTemplate node : nodes) {
            if (node.nodeType() != WorkflowNodeType.LOOP) {
                continue;
            }
            try {
                WorkflowLoopConfig.requireMaxIterations(node);
                WorkflowLoopConfig.maxNodeExecutions(node);
                WorkflowLoopConfig.maxElapsedTimeSeconds(node);
                WorkflowLoopOutputConfig.OutputStrategy outputStrategy = WorkflowLoopOutputConfig.resolve(node);
                WorkflowLoopOutputConfig.reducerConfig(node);
                if (outputStrategy == WorkflowLoopOutputConfig.OutputStrategy.REDUCE) {
                    String reducerKey = WorkflowLoopOutputConfig.reducerKey(node);
                    if (reducerKey == null) {
                        throw new IllegalArgumentException(
                                "LOOP REDUCE reducerKey must be configured: " + node.nodeKey()
                        );
                    }
                    if (loopReducerRegistry.find(reducerKey).isEmpty()) {
                        throw new IllegalArgumentException("LOOP REDUCE reducer is not registered: " + reducerKey);
                    }
                }
            } catch (IllegalArgumentException ex) {
                throw invalid(ex.getMessage(), Kind.LOOP_CONFIG_INVALID, node.nodeKey(), null);
            }
        }
    }

    static String requireExactlyOneNodeType(List<WorkflowNodeTemplate> nodes, WorkflowNodeType nodeType) {
        List<String> nodeKeys = nodes.stream()
                .filter(node -> node.nodeType() == nodeType)
                .map(WorkflowNodeTemplate::nodeKey)
                .toList();
        if (nodeKeys.size() != 1) {
            throw invalid("GRAPH workflow must contain exactly one " + nodeType.name(), Kind.START_COUNT_INVALID, null, null);
        }
        return nodeKeys.getFirst();
    }

    static List<String> requireAtLeastOneNodeType(List<WorkflowNodeTemplate> nodes, WorkflowNodeType nodeType) {
        List<String> nodeKeys = nodes.stream()
                .filter(node -> node.nodeType() == nodeType)
                .map(WorkflowNodeTemplate::nodeKey)
                .toList();
        if (nodeKeys.isEmpty()) {
            throw invalid("GRAPH workflow must contain at least one " + nodeType.name(), Kind.END_MISSING, null, null);
        }
        return nodeKeys;
    }

    static void requireEdgesReferenceExistingNodes(
            List<WorkflowGraphEdge> edges,
            Map<String, WorkflowNodeTemplate> nodesByKey
    ) {
        Set<String> edgeKeys = new HashSet<>();
        for (WorkflowGraphEdge edge : edges) {
            if (!edgeKeys.add(edge.edgeKey())) {
                throw invalid("GRAPH workflow edge keys must be unique", Kind.EDGE_KEY_DUPLICATE,
                        nodesByKey.containsKey(edge.sourceNodeKey()) ? edge.sourceNodeKey() : null, edge.edgeKey());
            }
            if (!nodesByKey.containsKey(edge.sourceNodeKey())) {
                throw invalid("GRAPH workflow edges must reference existing nodes", Kind.EDGE_SOURCE_INVALID,
                        nodesByKey.containsKey(edge.targetNodeKey()) ? edge.targetNodeKey() : null, edge.edgeKey());
            }
            if (!nodesByKey.containsKey(edge.targetNodeKey())) {
                throw invalid("GRAPH workflow edges must reference existing nodes", Kind.EDGE_TARGET_INVALID, edge.sourceNodeKey(), edge.edgeKey());
            }
        }
    }

    static Map<String, List<WorkflowGraphEdge>> edgesBySource(
            List<WorkflowGraphEdge> edges,
            Set<String> nodeKeys
    ) {
        Map<String, List<WorkflowGraphEdge>> outgoing = emptyEdgeMap(nodeKeys);
        for (WorkflowGraphEdge edge : edges) {
            outgoing.get(edge.sourceNodeKey()).add(edge);
        }
        return immutableEdgeMap(outgoing);
    }

    static Map<String, List<WorkflowGraphEdge>> edgesByTarget(
            List<WorkflowGraphEdge> edges,
            Set<String> nodeKeys
    ) {
        Map<String, List<WorkflowGraphEdge>> incoming = emptyEdgeMap(nodeKeys);
        for (WorkflowGraphEdge edge : edges) {
            incoming.get(edge.targetNodeKey()).add(edge);
        }
        return immutableEdgeMap(incoming);
    }

    private static Map<String, List<WorkflowGraphEdge>> emptyEdgeMap(Set<String> nodeKeys) {
        Map<String, List<WorkflowGraphEdge>> edgeMap = new LinkedHashMap<>();
        for (String nodeKey : nodeKeys) {
            edgeMap.put(nodeKey, new ArrayList<>());
        }
        return edgeMap;
    }

    private static Map<String, List<WorkflowGraphEdge>> immutableEdgeMap(Map<String, List<WorkflowGraphEdge>> edgeMap) {
        Map<String, List<WorkflowGraphEdge>> immutable = new LinkedHashMap<>();
        edgeMap.forEach((nodeKey, edges) -> immutable.put(nodeKey, List.copyOf(edges)));
        return Map.copyOf(immutable);
    }

    static void requireNoNonJoinMultipleIncomingEdges(
            Map<String, List<WorkflowGraphEdge>> incoming,
            Map<String, WorkflowNodeTemplate> nodesByKey
    ) {
        for (Map.Entry<String, List<WorkflowGraphEdge>> entry : incoming.entrySet()) {
            WorkflowNodeTemplate node = nodesByKey.get(entry.getKey());
            if (entry.getValue().size() > 1
                    && node.nodeType() != WorkflowNodeType.JOIN
                    && node.nodeType() != WorkflowNodeType.LOOP) {
                throw invalid("GRAPH workflow multiple incoming edges must target JOIN or LOOP", Kind.MULTIPLE_INCOMING_INVALID, node.nodeKey(), null);
            }
        }
    }

    static void requireJoinConfig(
            Map<String, List<WorkflowGraphEdge>> incoming,
            Map<String, WorkflowNodeTemplate> nodesByKey
    ) {
        for (WorkflowNodeTemplate node : nodesByKey.values()) {
            if (node.nodeType() != WorkflowNodeType.JOIN) {
                continue;
            }
            try {
                WorkflowJoinConfig.resolve(node, incoming.getOrDefault(node.nodeKey(), List.of()).size());
            } catch (IllegalArgumentException ex) {
                throw invalid(ex.getMessage(), Kind.JOIN_CONFIG_INVALID, node.nodeKey(), null);
            }
        }
    }

    static void requireApprovalConfig(
            Map<String, List<WorkflowGraphEdge>> outgoing,
            Map<String, WorkflowNodeTemplate> nodesByKey
    ) {
        for (WorkflowNodeTemplate node : nodesByKey.values()) {
            if (node.nodeType() != WorkflowNodeType.APPROVAL) {
                continue;
            }
            try {
                WorkflowApprovalConfig config = WorkflowApprovalConfig.parse(node.config());
                Set<String> ports = outgoing.getOrDefault(node.nodeKey(), List.of()).stream()
                        .map(WorkflowGraphEdge::sourcePort).collect(Collectors.toSet());
                if (!ports.containsAll(WorkflowApprovalConfig.DECISION_PORTS)) {
                    throw new IllegalArgumentException("APPROVAL must publish approved and rejected outgoing ports");
                }
                if (config.timeoutPort() != null && !ports.contains(config.timeoutPort())) {
                    throw new IllegalArgumentException("APPROVAL timeoutPort must reference a published outgoing port");
                }
            } catch (IllegalArgumentException | IllegalStateException ex) {
                throw invalid(ex.getMessage() + ": " + node.nodeKey(), Kind.APPROVAL_CONFIG_INVALID, node.nodeKey(), null);
            }
        }
    }

    static void requireLoopPorts(
            Map<String, List<WorkflowGraphEdge>> outgoing,
            Map<String, WorkflowNodeTemplate> nodesByKey
    ) {
        for (WorkflowNodeTemplate node : nodesByKey.values()) {
            if (node.nodeType() != WorkflowNodeType.LOOP) {
                continue;
            }
            Set<String> ports = outgoing.getOrDefault(node.nodeKey(), List.of()).stream()
                    .map(WorkflowGraphEdge::sourcePort)
                    .collect(Collectors.toUnmodifiableSet());
            if (!ports.contains("body") || !ports.contains("done")) {
                throw invalid("LOOP must publish body and done ports: " + node.nodeKey(), Kind.LOOP_PORTS_INVALID, node.nodeKey(), null);
            }
        }
    }

    static void requireAllNodesReachable(
            Map<String, List<WorkflowGraphEdge>> outgoing,
            String startNodeKey,
            Set<String> nodeKeys
    ) {
        Set<String> reachable = new LinkedHashSet<>();
        ArrayDeque<String> stack = new ArrayDeque<>();
        stack.push(startNodeKey);
        while (!stack.isEmpty()) {
            String nodeKey = stack.pop();
            if (!reachable.add(nodeKey)) {
                continue;
            }
            for (WorkflowGraphEdge edge : outgoing.getOrDefault(nodeKey, List.of())) {
                stack.push(edge.targetNodeKey());
            }
        }
        if (!reachable.containsAll(nodeKeys)) {
            throw invalid("GRAPH workflow contains unreachable nodes", Kind.NODE_UNREACHABLE,
                    nodeKeys.stream().filter(key -> !reachable.contains(key)).findFirst().orElse(null), null);
        }
    }

    static void requireNoPlainCycles(
            Map<String, List<WorkflowGraphEdge>> outgoing,
            String startNodeKey,
            Map<String, WorkflowNodeTemplate> nodesByKey
    ) {
        Set<String> visiting = new HashSet<>();
        Set<String> visited = new HashSet<>();
        detectCycle(startNodeKey, outgoing, nodesByKey, visiting, visited);
    }

    private static void detectCycle(
            String nodeKey,
            Map<String, List<WorkflowGraphEdge>> outgoing,
            Map<String, WorkflowNodeTemplate> nodesByKey,
            Set<String> visiting,
            Set<String> visited
    ) {
        if (visited.contains(nodeKey)) {
            return;
        }
        if (!visiting.add(nodeKey)) {
            throw invalid("GRAPH workflow contains a cycle without explicit LOOP scope", Kind.PLAIN_CYCLE, nodeKey, null);
        }
        for (WorkflowGraphEdge edge : outgoing.getOrDefault(nodeKey, List.of())) {
            if (visiting.contains(edge.targetNodeKey())) {
                WorkflowNodeTemplate targetNode = nodesByKey.get(edge.targetNodeKey());
                if (targetNode.nodeType() == WorkflowNodeType.LOOP) {
                    continue;
                }
                throw invalid("GRAPH workflow contains a cycle without explicit LOOP scope", Kind.PLAIN_CYCLE, nodeKey, edge.edgeKey());
            }
            detectCycle(edge.targetNodeKey(), outgoing, nodesByKey, visiting, visited);
        }
        visiting.remove(nodeKey);
        visited.add(nodeKey);
    }

    static WorkflowGraphValidationException invalid(String message, Kind kind, String nodeKey, String edgeKey) {
        return new WorkflowGraphValidationException(message, new WorkflowGraphDiagnostic(kind, nodeKey, edgeKey));
    }
}
