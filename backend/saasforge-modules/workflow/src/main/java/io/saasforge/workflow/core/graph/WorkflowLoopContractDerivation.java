package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ListShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerContract;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Finite structural/semantic LOOP rules; no source lookup, runtime values or version hashing. */
final class WorkflowLoopContractDerivation {
    static final Protection NORMAL = new Protection(WorkflowDataClassification.NORMAL, true, true);
    static final Set<String> ENGINE_KEYS = Set.of("loopOutputStrategy", "loopNodeKey", "reducerKey", "iterationCount", "reducedAt");

    private WorkflowLoopContractDerivation() { }

    record Scope(WorkflowNodeTemplate node, Set<String> bodyNodes, List<WorkflowGraphEdge> bodyEntries,
                 List<WorkflowGraphEdge> backedges, List<WorkflowGraphEdge> entries, boolean unsupported) { }

    static Map<String, Scope> scopes(Map<String, WorkflowNodeTemplate> nodes, CompiledWorkflowGraph graph) {
        Map<String, Scope> result = new LinkedHashMap<>();
        for (WorkflowNodeTemplate node : nodes.values()) {
            if (node.nodeType() != WorkflowNodeType.LOOP) continue;
            List<WorkflowGraphEdge> bodyEntries = graph.outgoingEdges(node.nodeKey()).stream()
                    .filter(edge -> edge.sourcePort().equals("body")).toList();
            Set<String> body = new LinkedHashSet<>();
            List<WorkflowGraphEdge> backedges = new ArrayList<>();
            ArrayDeque<WorkflowGraphEdge> queue = new ArrayDeque<>(bodyEntries);
            Set<String> visitedEdges = new LinkedHashSet<>();
            boolean nested = false;
            while (!queue.isEmpty()) {
                WorkflowGraphEdge edge = queue.removeFirst();
                if (!visitedEdges.add(edge.edgeKey())) continue;
                if (edge.targetNodeKey().equals(node.nodeKey())) { backedges.add(edge); continue; }
                String target = edge.targetNodeKey();
                if (!body.add(target)) continue;
                if (nodes.get(target).nodeType() == WorkflowNodeType.LOOP) { nested = true; continue; }
                queue.addAll(graph.outgoingEdges(target));
            }
            Set<String> backKeys = new LinkedHashSet<>();
            backedges.forEach(edge -> backKeys.add(edge.edgeKey()));
            List<WorkflowGraphEdge> entries = graph.incomingEdges(node.nodeKey()).stream()
                    .filter(edge -> !backKeys.contains(edge.edgeKey())).toList();
            result.put(node.nodeKey(), new Scope(node, Set.copyOf(body), bodyEntries, List.copyOf(backedges), entries, nested));
        }
        Set<String> overlapping = new LinkedHashSet<>();
        for (Scope left : result.values()) {
            for (Scope right : result.values()) {
                if (left == right) continue;
                if (left.bodyNodes().contains(right.node().nodeKey())
                        || left.bodyNodes().stream().anyMatch(right.bodyNodes()::contains)) {
                    overlapping.add(left.node().nodeKey()); overlapping.add(right.node().nodeKey());
                }
            }
        }
        result.replaceAll((key, scope) -> overlapping.contains(key)
                ? new Scope(scope.node(), scope.bodyNodes(), scope.bodyEntries(), scope.backedges(), scope.entries(), true) : scope);
        return result;
    }

    static boolean semanticEquals(WorkflowValueShape left, WorkflowValueShape right) {
        return semanticEquals(left, NORMAL, right, NORMAL);
    }

    private static boolean semanticEquals(WorkflowValueShape left, Protection leftAncestor,
            WorkflowValueShape right, Protection rightAncestor) {
        Protection leftEffective = merge(leftAncestor, left.protection());
        Protection rightEffective = merge(rightAncestor, right.protection());
        if (left.nullable() != right.nullable() || !leftEffective.equals(rightEffective)) return false;
        if (left instanceof Scalar a && right instanceof Scalar b) return a.type() == b.type();
        if (left instanceof ListShape a && right instanceof ListShape b) {
            return a.minItems() == b.minItems() && a.maxItems() == b.maxItems()
                    && semanticEquals(a.items(), leftEffective, b.items(), rightEffective);
        }
        if (left instanceof ObjectShape a && right instanceof ObjectShape b) {
            if (!a.properties().keySet().equals(b.properties().keySet())) return false;
            for (String key : a.properties().keySet()) {
                Property x = a.properties().get(key), y = b.properties().get(key);
                if (x.required() != y.required() || !semanticEquals(x.shape(), leftEffective, y.shape(), rightEffective)) return false;
            }
            return true;
        }
        return false;
    }

    static int collectionBound(Scope scope, CompiledWorkflowGraph graph) {
        var configured = WorkflowLoopConfig.maxNodeExecutions(scope.node());
        if (configured.isPresent()) return configured.getAsInt();
        Map<String, Integer> indegree = new LinkedHashMap<>();
        Map<String, Integer> activations = new LinkedHashMap<>();
        for (String node : scope.bodyNodes()) { indegree.put(node, 0); activations.put(node, 0); }
        for (String node : scope.bodyNodes()) for (WorkflowGraphEdge edge : graph.outgoingEdges(node)) {
            if (scope.bodyNodes().contains(edge.targetNodeKey())) indegree.merge(edge.targetNodeKey(), 1, Integer::sum);
        }
        for (WorkflowGraphEdge edge : scope.bodyEntries()) if (activations.containsKey(edge.targetNodeKey())) {
            activations.merge(edge.targetNodeKey(), 1, WorkflowLoopContractDerivation::saturate);
        }
        ArrayDeque<String> queue = new ArrayDeque<>();
        indegree.forEach((node, count) -> { if (count == 0) queue.addLast(node); });
        int total = 0, visited = 0;
        while (!queue.isEmpty()) {
            String node = queue.removeFirst(); visited++;
            int count = activations.get(node);
            total = saturate(total, count);
            for (WorkflowGraphEdge edge : graph.outgoingEdges(node)) {
                String target = edge.targetNodeKey();
                if (!indegree.containsKey(target)) continue;
                activations.merge(target, count, WorkflowLoopContractDerivation::saturate);
                if (indegree.merge(target, -1, Integer::sum) == 0) queue.addLast(target);
            }
        }
        return visited == scope.bodyNodes().size() ? total : 513;
    }

    private static int saturate(int left, int right) { return Math.min(513, left + right); }

    static ObjectShape collect(ObjectShape carry, ObjectShape body, int iterations, int outputs, String fact) {
        List<String> facts = List.of(fact);
        ObjectShape output = object(facts, Map.of("nodeKey", required(scalar(WorkflowDataType.STRING, facts)), "outputRefs", required(body)));
        ObjectShape iteration = object(facts, Map.of("iterationNo", required(scalar(WorkflowDataType.NUMBER, facts)),
                "nodeOutputs", required(new ListShape(false, NORMAL, facts, 0, outputs, output))));
        return WorkflowValueShape.requireContractRoot(object(facts, Map.of(
                "loopOutputStrategy", required(scalar(WorkflowDataType.STRING, facts)), "loopNodeKey", required(scalar(WorkflowDataType.STRING, facts)),
                "lastOutputRefs", required(carry), "iterations", required(new ListShape(false, NORMAL, facts, 0, iterations, iteration)))));
    }

    static boolean accepts(WorkflowLoopReducerContract declaration, Map<String, ObjectShape> bodyShapes) {
        ObjectShape accepted = declaration.acceptedIterationShape();
        ObjectShape outputs = (ObjectShape) accepted.properties().get("nodeOutputs").shape();
        Protection inherited = merge(accepted.protection(), outputs.protection());
        for (Map.Entry<String, ObjectShape> entry : bodyShapes.entrySet()) {
            Property property = outputs.properties().get(entry.getKey());
            if (property == null || property.required()
                    || !semanticEquals(property.shape(), inherited, entry.getValue(), NORMAL)) return false;
        }
        return true;
    }

    static ObjectShape reduce(WorkflowLoopReducerContract declaration, List<ObjectShape> consumed, String reducerFact, String envelopeFact) {
        Protection consumedProtection = NORMAL;
        Set<String> consumedFacts = new java.util.TreeSet<>();
        for (ObjectShape shape : consumed) {
            consumedProtection = merge(consumedProtection, WorkflowValueShapeProjection.subtreeProtection(shape));
            collectFacts(shape, consumedFacts);
        }
        consumedFacts.add(reducerFact);
        Protection protection = merge(consumedProtection, declaration.outputShape().protection());
        Map<String, Property> properties = new TreeMap<>();
        for (Map.Entry<String, Property> entry : declaration.outputShape().properties().entrySet()) {
            if (!ENGINE_KEYS.contains(entry.getKey())) properties.put(entry.getKey(), new Property(entry.getValue().required(),
                    protect(entry.getValue().shape(), protection, List.copyOf(consumedFacts))));
        }
        for (String key : ENGINE_KEYS) properties.put(key, required(scalar(
                key.equals("iterationCount") ? WorkflowDataType.NUMBER : WorkflowDataType.STRING, List.of(envelopeFact))));
        // Engine-owned siblings must not inherit the reducer's consumed-input protection or origins.
        return WorkflowValueShape.requireContractRoot(object(List.of(envelopeFact), properties));
    }

    private static WorkflowValueShape protect(WorkflowValueShape shape, Protection protection, List<String> facts) {
        Protection combined = merge(protection, shape.protection());
        return switch (shape) {
            case Scalar scalar -> new Scalar(scalar.type(), scalar.nullable(), combined, facts);
            case ObjectShape object -> {
                Map<String, Property> properties = new TreeMap<>();
                object.properties().forEach((key, property) -> properties.put(key, new Property(property.required(), protect(property.shape(), combined, facts))));
                yield new ObjectShape(object.nullable(), combined, facts, properties);
            }
            case ListShape list -> new ListShape(list.nullable(), combined, facts, list.minItems(), list.maxItems(), protect(list.items(), combined, facts));
        };
    }

    static void collectFacts(WorkflowValueShape shape, Set<String> facts) {
        facts.addAll(shape.sourceFactIds());
        switch (shape) {
            case Scalar ignored -> { }
            case ObjectShape object -> object.properties().values().forEach(property -> collectFacts(property.shape(), facts));
            case ListShape list -> collectFacts(list.items(), facts);
        }
    }

    static Protection merge(Protection left, Protection right) {
        return new Protection(left.classification().ordinal() >= right.classification().ordinal() ? left.classification() : right.classification(),
                left.exposable() && right.exposable(), left.writable() && right.writable());
    }

    static Scalar scalar(WorkflowDataType type, List<String> facts) { return new Scalar(type, false, NORMAL, facts); }
    static Property required(WorkflowValueShape shape) { return new Property(true, shape); }
    static ObjectShape object(List<String> facts, Map<String, Property> properties) { return new ObjectShape(false, NORMAL, facts, properties); }
}
