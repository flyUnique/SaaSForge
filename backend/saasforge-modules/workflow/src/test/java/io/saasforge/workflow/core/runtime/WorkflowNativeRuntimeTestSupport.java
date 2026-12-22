package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.WorkflowFlowMode;

import io.saasforge.expression.model.ExpressionEvaluationReceipt;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.workflow.adapter.json.WorkflowCompiledWireFixtures;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.CompiledWorkflowCondition;
import io.saasforge.workflow.core.condition.CompiledWorkflowConditionRule;
import io.saasforge.workflow.core.condition.WorkflowConditionMode;
import io.saasforge.workflow.core.graph.CompiledWorkflowRelease;
import io.saasforge.workflow.core.graph.WorkflowCompiledExecutionSnapshot;
import io.saasforge.workflow.core.graph.WorkflowCompiledWire;
import io.saasforge.workflow.core.graph.WorkflowEdgeInputMapping;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Runtime tests supply authenticated plans and an expression-port test double, never a production legacy adapter. */
final class WorkflowNativeRuntimeTestSupport {
    private WorkflowNativeRuntimeTestSupport() { }

    static WorkflowTemplate published(WorkflowTemplate template) {
        if (template.flowMode() != io.saasforge.workflow.core.WorkflowFlowMode.GRAPH || template.contentHash() != null) {
            return template;
        }
        List<WorkflowNodeTemplate> nodes = new ArrayList<>();
        Map<String, CompiledWorkflowCondition> plans = new LinkedHashMap<>();
        for (WorkflowNodeTemplate node : template.nodes()) {
            if (node.nodeType() == WorkflowNodeType.CONDITION || node.nodeType() == WorkflowNodeType.LOOP) {
                Map<String, Object> config = new LinkedHashMap<>(node.config());
                config.remove("conditionKey");
                config.put("condition", Map.of("schemaVersion", 1));
                node = new WorkflowNodeTemplate(node.nodeKey(), node.nodeName(), node.nodeType(), node.ownerType(),
                        node.viewCode(), node.sortNo(), node.required(), node.nextRules(), node.actionSchema(), config, node.extension());
                String key = node.nodeKey();
                var ports = template.graphDefinition().edges().stream().filter(edge -> edge.sourceNodeKey().equals(key))
                        .map(WorkflowGraphEdge::sourcePort).distinct().toList();
                List<CompiledWorkflowConditionRule> rules = new ArrayList<>();
                for (int index = 0; index < ports.size(); index++) {
                    rules.add(new CompiledWorkflowConditionRule("r" + index, ports.get(index), index,
                            WorkflowCompiledWireFixtures.plan()));
                }
                plans.put(key, new CompiledWorkflowCondition.Native(node.nodeType() == WorkflowNodeType.LOOP
                        ? WorkflowConditionMode.EXCLUSIVE : WorkflowConditionMode.INCLUSIVE, null, rules));
            }
            nodes.add(node);
        }
        WorkflowTemplate authored = WorkflowPublishedReleaseFixtures.identity(WorkflowPublishedReleaseFixtures.nodes(template, nodes),
                template.id() == null ? io.saasforge.common.id.MybatisPlusIdGenerator.nextId() : template.id(), template.appId(), template.tenantId(), template.flowCode(),
                template.version(), template.flowMode(), template.status());
        String start = nodes.stream().filter(node -> node.nodeType() == WorkflowNodeType.START).findFirst().orElseThrow().nodeKey();
        var hasher = WorkflowPublishedReleaseFixtures.HASHER;
        String authoring = hasher.authoringDigest(authored);
        var edges = template.graphDefinition().edges().stream().sorted(java.util.Comparator.comparing(WorkflowGraphEdge::edgeKey)).toList();
        var ends = nodes.stream().filter(node -> node.nodeType() == WorkflowNodeType.END).map(WorkflowNodeTemplate::nodeKey).sorted().toList();
        Map<String, WorkflowEdgeInputMapping> mappings = new LinkedHashMap<>();
        edges.forEach(edge -> mappings.put(edge.edgeKey(), WorkflowEdgeInputMapping.passthrough()));
        String digest = hasher.graphDigest(Map.of("startNodeKey", start, "endNodeKeys", ends, "edges", edges.stream()
                .map(edge -> Map.of("edgeKey", edge.edgeKey(), "sourceNodeKey", edge.sourceNodeKey(), "sourcePort", edge.sourcePort(),
                        "targetNodeKey", edge.targetNodeKey())).toList()));
        Map<String, Object> wire = new WorkflowCompiledWire(hasher).write(new WorkflowCompiledExecutionSnapshot(digest,
                start, ends, edges, plans, mappings, authoring));
        String hash = hasher.releaseHash(authoring, wire);
        return WorkflowPublishedReleaseFixtures.payload(authored,
                WorkflowPublishedReleaseFixtures.CODEC.encode(new CompiledWorkflowRelease(wire, hash)), hash);
    }

    @SuppressWarnings("unchecked")
    static WorkflowNativeConditionEvaluator evaluator(io.saasforge.workflow.port.WorkflowTemplateRepository templates,
            TestWorkflowPortSelector decisions) {
        AtomicReference<List<String>> selected = new AtomicReference<>(List.of());
        return new WorkflowNativeConditionEvaluator((plan, request) -> {
            var identity = request.identity();
            var workflow = (Map<String, Object>) request.context().get("workflow");
            Long appId = identity.scope() instanceof io.saasforge.expression.model.ExpressionScopeKey.App app ? app.appId()
                    : ((io.saasforge.expression.model.ExpressionScopeKey.Tenant) identity.scope()).appId();
            Long tenantId = identity.scope() instanceof io.saasforge.expression.model.ExpressionScopeKey.Tenant tenant ? tenant.tenantId() : null;
            WorkflowTemplate template = templates.findByIdForRuntime(appId, tenantId, Long.valueOf(identity.resourceId())).orElseThrow();
            String key = (String) workflow.get("nodeKey");
            List<String> ports = template.graphDefinition().edges().stream().filter(edge -> edge.sourceNodeKey().equals(key))
                    .map(WorkflowGraphEdge::sourcePort).distinct().toList();
            if (identity.expressionKey().equals("r0")) {
                selected.set(decisions.evaluate(key, (Map<String, Object>) request.context().get("input"), ports));
                if (!ports.containsAll(selected.get())) { throw new IllegalStateException("Control selected unpublished port"); }
            }
            int index = Integer.parseInt(identity.expressionKey().substring(1));
            return new ExpressionEvaluationResult(selected.get().contains(ports.get(index)),
                    new ExpressionEvaluationReceipt("test", "v1", "v1", "test", "test", 0, "SUCCEEDED"));
        });
    }
}
