package io.saasforge.workflow.core.runtime;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.adapter.json.JacksonWorkflowCompiledPayloadCodec;
import io.saasforge.workflow.adapter.json.WorkflowCompiledWireFixtures;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.CompiledWorkflowRelease;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Handwritten v1 wire with independently selected topology; never a publisher oracle. */
final class WorkflowPublishedReleaseFixtures {
    static final WorkflowTemplateContentHasher HASHER = new WorkflowTemplateContentHasher();
    static final JacksonWorkflowCompiledPayloadCodec CODEC = new JacksonWorkflowCompiledPayloadCodec(new tools.jackson.databind.json.JsonMapper(), HASHER);
    static final String OTHER_HASH = "sha256:" + "f".repeat(64);

    private WorkflowPublishedReleaseFixtures() { }

    static WorkflowNodeTemplate node(String key, WorkflowNodeType type, Map<String, Object> config) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "workflow.node", 10,
                true, Map.of(), Map.of(), config, Map.of());
    }

    static WorkflowGraphEdge edge(String key, String from, String port, String to) {
        return new WorkflowGraphEdge(key, from, port, to, Map.of("oldIgnoredMapping", "$.secret"));
    }

    static WorkflowTemplate legacy() {
        return template(List.of(node("start", WorkflowNodeType.START, Map.of()),
                        node("gate", WorkflowNodeType.CONDITION, Map.of("conditionKey", "old-selector")),
                        node("end", WorkflowNodeType.END, Map.of())),
                List.of(edge("z", "start", "done", "gate"), edge("a", "gate", "yes", "end")));
    }

    static WorkflowTemplate nativeTemplate(Object marker) {
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("schemaVersion", marker);
        // No author source/rules/provider: loading must use only the published plan.
        return nodes(legacy(), List.of(node("start", WorkflowNodeType.START, Map.of()),
                node("gate", WorkflowNodeType.CONDITION, Map.of("condition", condition)),
                node("end", WorkflowNodeType.END, Map.of())));
    }

    static WorkflowTemplate template(List<WorkflowNodeTemplate> nodes, List<WorkflowGraphEdge> edges) {
        return new WorkflowTemplate(9001L, 11L, null, "flow", "Flow", WorkflowFlowMode.GRAPH, 3,
                WorkflowTemplateStatus.PUBLISHED, "scope", nodes, Map.of("extension", List.of("retained")),
                new WorkflowGraphDefinition(edges, Map.of(), Map.of("layout", "retained")),
                Map.of(), null, "description", null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowPublishedReleaseFixtures"), java.time.Instant.EPOCH));
    }

    static WorkflowTemplate nodes(WorkflowTemplate t, List<WorkflowNodeTemplate> nodes) {
        return new WorkflowTemplate(t.id(), t.appId(), t.tenantId(), t.flowCode(), t.flowName(), t.flowMode(),
                t.version(), t.status(), t.serviceScope(), nodes, t.templateConfig(), t.graphDefinition(),
                t.compiledPayload(), t.contentHash(), t.description(), t.publishedAt(), t.audit());
    }

    static WorkflowTemplate edges(WorkflowTemplate t, List<WorkflowGraphEdge> edges) {
        return new WorkflowTemplate(t.id(), t.appId(), t.tenantId(), t.flowCode(), t.flowName(), t.flowMode(),
                t.version(), t.status(), t.serviceScope(), t.nodes(), t.templateConfig(),
                new WorkflowGraphDefinition(edges, t.graphDefinition().limits(), t.graphDefinition().designerPayload()),
                t.compiledPayload(), t.contentHash(), t.description(), t.publishedAt(), t.audit());
    }

    static WorkflowTemplate identity(WorkflowTemplate t, Long id, Long app, Long tenant, String flow,
            int version, WorkflowFlowMode mode, WorkflowTemplateStatus status) {
        return new WorkflowTemplate(id, app, tenant, flow, t.flowName(), mode, version, status, t.serviceScope(),
                t.nodes(), t.templateConfig(), t.graphDefinition(), t.compiledPayload(), t.contentHash(), t.description(), t.publishedAt(), t.audit());
    }

    static WorkflowTemplate payload(WorkflowTemplate t, Map<String, Object> payload, String hash) {
        return new WorkflowTemplate(t.id(), t.appId(), t.tenantId(), t.flowCode(), t.flowName(), t.flowMode(),
                t.version(), t.status(), t.serviceScope(), t.nodes(), t.templateConfig(), t.graphDefinition(),
                payload, hash, t.description(), t.publishedAt(), t.audit());
    }

    static WorkflowInstance instance(Long id, String hash) {
        return instance(11L, 101L, 7001L, "flow", 3, WorkflowFlowMode.GRAPH, id, hash);
    }

    static WorkflowInstance instance(Long app, Long tenant, Long run, String flow, int version,
            WorkflowFlowMode mode, Long id, String hash) {
        return new WorkflowInstance(tenant, app, run, flow, mode, version, WorkflowInstanceStatus.COMPLETED, null, null, null, null, null, 0, id, hash);
    }

    static Map<String, Object> raw(WorkflowTemplate t, boolean nativeCondition) {
        Map<String, Object> graph = new LinkedHashMap<>();
        graph.put("startNodeKey", "start");
        graph.put("endNodeKeys", t.nodes().stream().filter(n -> n.nodeType() == WorkflowNodeType.END)
                .map(WorkflowNodeTemplate::nodeKey).sorted().toList());
        graph.put("edges", new ArrayList<>(t.graphDefinition().edges().stream()
                .sorted(Comparator.comparing(WorkflowGraphEdge::edgeKey))
                .map(e -> new LinkedHashMap<String, Object>(Map.of("edgeKey", e.edgeKey(), "sourceNodeKey", e.sourceNodeKey(),
                        "sourcePort", e.sourcePort(), "targetNodeKey", e.targetNodeKey()))).toList()));
        Map<String, Object> conditions = new LinkedHashMap<>();
        for (var node : t.nodes()) {
            if (node.nodeType() != WorkflowNodeType.CONDITION && node.nodeType() != WorkflowNodeType.LOOP) { continue; }
            Map<String, Object> value = new LinkedHashMap<>();
            if (nativeCondition) {
                value.put("executionMode", "NATIVE");
                value.put("schemaVersion", 1);
                value.put("mode", "EXCLUSIVE");
                value.put("defaultPort", null);
                Map<String, Object> rule = new LinkedHashMap<>(WorkflowCompiledWireFixtures.rule());
                if (node.nodeType() == WorkflowNodeType.LOOP) { rule.put("portKey", "body"); value.put("defaultPort", "done"); }
                value.put("rules", List.of(rule));
            } else {
                value.put("executionMode", "LEGACY");
                value.put("conditionKey", "old-selector");
            }
            conditions.put(node.nodeKey(), value);
        }
        Map<String, Object> mappings = new LinkedHashMap<>();
        t.graphDefinition().edges().forEach(e -> mappings.put(e.edgeKey(), Map.of("mode", "PASSTHROUGH", "entries", List.of())));
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("graph", graph);
        raw.put("conditions", conditions);
        raw.put("edgeInputMappings", mappings);
        raw.put("release", Map.of("authoringDigest", HASHER.authoringDigest(t)));
        raw.put("extensions", Map.of("opaque", List.of("retained")));
        rehashGraph(raw);
        return raw;
    }

    static WorkflowTemplate compiled(WorkflowTemplate t, boolean nativeCondition) {
        return compiled(t, nativeCondition, raw -> { });
    }

    static WorkflowTemplate compiled(WorkflowTemplate t, boolean nativeCondition, Consumer<Map<String, Object>> mutate) {
        Map<String, Object> raw = raw(t, nativeCondition);
        mutate.accept(raw);
        rehashGraph(raw);
        String hash = HASHER.releaseHash(HASHER.authoringDigest(t), raw);
        Map<String, Object> envelope = new LinkedHashMap<>(raw);
        envelope.put("schemaVersion", 1);
        envelope.put("release", Map.of("authoringDigest", HASHER.authoringDigest(t), "contentHash", hash));
        return payload(t, envelope, hash);
    }

    static void rehashGraph(Map<String, Object> raw) {
        Map<String, Object> graph = map(raw.get("graph"));
        graph.remove("graphDigest");
        graph.put("graphDigest", HASHER.graphDigest(graph));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) { return (Map<String, Object>) value; }
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object value) { return (List<Map<String, Object>>) value; }
}
