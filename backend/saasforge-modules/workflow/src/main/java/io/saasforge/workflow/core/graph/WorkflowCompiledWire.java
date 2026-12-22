package io.saasforge.workflow.core.graph;

import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.condition.CompiledWorkflowCondition;
import io.saasforge.workflow.core.condition.CompiledWorkflowConditionRule;
import io.saasforge.workflow.core.condition.WorkflowConditionMode;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.bool;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.digest;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.enumeration;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.exact;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.integer;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.list;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.nullableEnum;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.object;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.require;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.strings;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.text;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.values;

/** Exact nested v1 execution wire shared by persistence codec and template-aware runtime loader. */
public final class WorkflowCompiledWire {
    private final WorkflowTemplateContentHasher hasher;
    private final WorkflowExpressionPlanWire plans = new WorkflowExpressionPlanWire();

    public WorkflowCompiledWire(WorkflowTemplateContentHasher hasher) { this.hasher = Objects.requireNonNull(hasher, "hasher"); }

    public WorkflowCompiledExecutionSnapshot read(Map<String, Object> raw) {
        try {
            Map<String, Object> payload = JsonValues.immutableJsonMap(raw, "payload");
            require(!payload.containsKey("schemaVersion"));
            Map<String, Object> graph = exact(payload.get("graph"), "graphDigest", "startNodeKey", "endNodeKeys", "edges");
            String graphDigest = digest(graph.remove("graphDigest"));
            require(graphDigest.equals(hasher.graphDigest(graph)));
            String start = graphText(graph.get("startNodeKey"));
            List<String> ends = new ArrayList<>();
            for (Object item : list(graph.get("endNodeKeys"))) {
                String end = graphText(item);
                require(ends.isEmpty() || ends.getLast().compareTo(end) < 0);
                ends.add(end);
            }
            require(!ends.isEmpty() && !ends.contains(start));
            List<WorkflowGraphEdge> edges = edges(graph.get("edges"));
            Set<String> nodeKeys = new HashSet<>();
            Set<String> edgeKeys = new HashSet<>();
            edges.forEach(edge -> { nodeKeys.add(edge.sourceNodeKey()); nodeKeys.add(edge.targetNodeKey()); edgeKeys.add(edge.edgeKey()); });
            require(nodeKeys.contains(start) && nodeKeys.containsAll(ends));
            requireReachable(start, edges, nodeKeys);
            Map<String, CompiledWorkflowCondition> conditions = new TreeMap<>();
            object(payload.get("conditions")).forEach((nodeKey, condition) -> {
                graphText(nodeKey);
                require(nodeKeys.contains(nodeKey) && !nodeKey.equals(start) && !ends.contains(nodeKey));
                Set<String> ports = new HashSet<>();
                edges.stream().filter(edge -> edge.sourceNodeKey().equals(nodeKey)).forEach(edge -> ports.add(edge.sourcePort()));
                CompiledWorkflowCondition parsed = condition(condition, ports);
                if (parsed instanceof CompiledWorkflowCondition.Native) { text(nodeKey); }
                conditions.put(nodeKey, parsed);
            });
            Map<String, WorkflowEdgeInputMapping> mappings = new TreeMap<>();
            Map<String, Object> rawMappings = object(payload.get("edgeInputMappings"));
            require(rawMappings.keySet().equals(edgeKeys));
            rawMappings.forEach((key, value) -> mappings.put(key, mapping(value)));
            String authoring = digest(exact(payload.get("release"), "authoringDigest").get("authoringDigest"));
            return new WorkflowCompiledExecutionSnapshot(graphDigest, start, ends, edges, conditions, mappings, authoring);
        } catch (RuntimeException ignored) {
            throw invalid();
        }
    }

    public Map<String, Object> write(WorkflowCompiledExecutionSnapshot snapshot) {
        try {
            Map<String, Object> graph = graphValue(snapshot.startNodeKey(), snapshot.endNodeKeys(), snapshot.edges());
            graph.put("graphDigest", snapshot.graphDigest());
            Map<String, Object> conditions = new TreeMap<>();
            snapshot.conditions().forEach((key, value) -> conditions.put(key, condition(value)));
            Map<String, Object> mappings = new TreeMap<>();
            snapshot.edgeInputMappings().forEach((key, value) -> mappings.put(key, mapping(value)));
            Map<String, Object> raw = values("graph", graph, "conditions", conditions, "edgeInputMappings", mappings,
                    "release", values("authoringDigest", snapshot.authoringDigest()));
            read(raw);
            return JsonValues.immutableJsonMap(raw, "payload");
        } catch (RuntimeException ignored) {
            throw invalid();
        }
    }

    static Map<String, Object> graphValue(String start, List<String> ends, List<WorkflowGraphEdge> edges) {
        return values("startNodeKey", start, "endNodeKeys", ends, "edges", edges.stream().map(edge -> values(
                "edgeKey", edge.edgeKey(), "sourceNodeKey", edge.sourceNodeKey(), "sourcePort", edge.sourcePort(), "targetNodeKey", edge.targetNodeKey())).toList());
    }

    private List<WorkflowGraphEdge> edges(Object raw) {
        List<WorkflowGraphEdge> edges = new ArrayList<>();
        String previous = null;
        for (Object item : list(raw)) {
            Map<String, Object> edge = exact(item, "edgeKey", "sourceNodeKey", "sourcePort", "targetNodeKey");
            String key = graphText(edge.get("edgeKey"));
            require(previous == null || previous.compareTo(key) < 0);
            previous = key;
            edges.add(new WorkflowGraphEdge(key, graphText(edge.get("sourceNodeKey")), graphText(edge.get("sourcePort")), graphText(edge.get("targetNodeKey")), Map.of()));
        }
        return List.copyOf(edges);
    }

    private void requireReachable(String start, List<WorkflowGraphEdge> edges, Set<String> nodeKeys) {
        Set<String> seen = new HashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.add(start);
        while (!queue.isEmpty()) {
            String key = queue.remove();
            if (seen.add(key)) { edges.stream().filter(edge -> edge.sourceNodeKey().equals(key)).forEach(edge -> queue.add(edge.targetNodeKey())); }
        }
        require(seen.equals(nodeKeys));
    }

    private CompiledWorkflowCondition condition(Object raw, Set<String> ports) {
        Map<String, Object> value = object(raw);
        String mode = text(value.get("executionMode"));
        require(mode.equals("NATIVE"));
        exact(value, "executionMode", "schemaVersion", "mode", "defaultPort", "rules");
        require(integer(value.get("schemaVersion")) == 1);
        String defaultPort = value.get("defaultPort") == null ? null : text(value.get("defaultPort"));
        require(defaultPort == null || ports.contains(defaultPort));
        require(list(value.get("rules")).size() <= 64);
        List<CompiledWorkflowConditionRule> rules = new ArrayList<>();
        for (Object item : list(value.get("rules"))) {
            Map<String, Object> rule = exact(item, "ruleKey", "portKey", "priority", "definition", "contextSchemaSnapshot", "policySnapshot",
                    "engineArtifactVersion", "securityProfileVersion", "normalizedExpressionDigest", "functionRegistryDigest", "contextSchemaDigest", "policyDigest", "resultType");
            String port = text(rule.get("portKey"));
            require(ports.contains(port));
            rules.add(new CompiledWorkflowConditionRule(text(rule.get("ruleKey")), port, integer(rule.get("priority")), plans.read(rule)));
        }
        return new CompiledWorkflowCondition.Native(enumeration(WorkflowConditionMode.class, value.get("mode")), defaultPort, rules);
    }

    private Map<String, Object> condition(CompiledWorkflowCondition condition) {
        return switch (condition) {
            case CompiledWorkflowCondition.Native nativeCondition -> values("executionMode", "NATIVE", "schemaVersion", 1,
                    "mode", nativeCondition.mode().name(), "defaultPort", nativeCondition.defaultPort(), "rules", nativeCondition.rules().stream().map(rule -> {
                        Map<String, Object> value = plans.write(rule.plan());
                        value.put("ruleKey", rule.ruleKey()); value.put("portKey", rule.portKey()); value.put("priority", rule.priority());
                        return value;
                    }).toList());
        };
    }

    private WorkflowEdgeInputMapping mapping(Object raw) {
        Map<String, Object> mapping = exact(raw, "mode", "entries");
        List<WorkflowEdgeInputMapping.Entry> entries = new ArrayList<>();
        for (Object item : list(mapping.get("entries"))) {
            Map<String, Object> entry = exact(item, "targetSegments", "sourceSegments", "required", "sourceType", "sourceElementType", "sourceNullable",
                    "targetType", "targetElementType", "targetNullable");
            entries.add(new WorkflowEdgeInputMapping.Entry(strings(entry.get("targetSegments"), false), strings(entry.get("sourceSegments"), false),
                    bool(entry.get("required")), enumeration(WorkflowDataType.class, entry.get("sourceType")), nullableEnum(WorkflowDataType.class, entry.get("sourceElementType")),
                    bool(entry.get("sourceNullable")), enumeration(WorkflowDataType.class, entry.get("targetType")), nullableEnum(WorkflowDataType.class, entry.get("targetElementType")),
                    bool(entry.get("targetNullable"))));
        }
        WorkflowEdgeInputMapping result = new WorkflowEdgeInputMapping(enumeration(WorkflowEdgeInputMapping.Mode.class, mapping.get("mode")), entries);
        require(result.entries().equals(entries));
        return result;
    }

    private Map<String, Object> mapping(WorkflowEdgeInputMapping mapping) {
        return values("mode", mapping.mode().name(), "entries", mapping.entries().stream().map(entry -> values("targetSegments", entry.targetSegments(),
                "sourceSegments", entry.sourceSegments(), "required", entry.required(), "sourceType", entry.sourceType().name(),
                "sourceElementType", entry.sourceElementType() == null ? null : entry.sourceElementType().name(), "sourceNullable", entry.sourceNullable(),
                "targetType", entry.targetType().name(), "targetElementType", entry.targetElementType() == null ? null : entry.targetElementType().name(),
                "targetNullable", entry.targetNullable())).toList());
    }

    public static IllegalArgumentException invalid() { return new IllegalArgumentException("Compiled workflow payload is invalid"); }

    private String graphText(Object raw) {
        require(raw instanceof String value && !value.isBlank());
        return JsonValues.requireValidUtf16((String) raw, "graph key");
    }
}
