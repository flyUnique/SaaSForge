package io.saasforge.workflow.core.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest;
import io.saasforge.workflow.core.graph.WorkflowDataClassification;
import io.saasforge.workflow.core.graph.WorkflowDataField;
import io.saasforge.workflow.core.graph.WorkflowDataSchema;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class WorkflowValidationFixtures {
    private WorkflowValidationFixtures() { }
    public static final WorkflowDataSchema SCHEMA = new WorkflowDataSchema("input", "v7", WorkflowDataClassification.NORMAL, true,
            List.of(new WorkflowDataField("ok", WorkflowDataType.BOOLEAN, null, false, true, WorkflowDataClassification.NORMAL, true, true)));

    public static WorkflowNodeTemplate node(String key, int order, WorkflowNodeType type, Map<String, Object> config) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "", order, true, Map.of(), Map.of(), config, Map.of());
    }
    public static Map<String, Object> rule(String key, int priority) {
        var rule = new LinkedHashMap<String, Object>();
        rule.put("ruleKey", key); rule.put("portKey", "yes"); rule.put("priority", priority); rule.put("authoringMode", "EXPRESSION");
        rule.put("expression", Map.of("providerCode", "OTHER", "providerContractVersion", "2", "dialectVersion", "D", "source", "input.ok == true"));
        return rule;
    }
    public static Map<String, Object> condition(List<Map<String, Object>> rules) {
        return Map.of("condition", Map.of("schemaVersion", 1, "mode", "EXCLUSIVE", "rules", rules));
    }
    public static WorkflowTemplate graph(Long app, Long tenant, Long id, List<WorkflowNodeTemplate> conditions, Map<String, Object> mapping) {
        var nodes = new ArrayList<WorkflowNodeTemplate>();
        nodes.add(node("start", 0, WorkflowNodeType.START, Map.of()));
        nodes.addAll(conditions);
        nodes.add(node("end", 99, WorkflowNodeType.END, Map.of()));
        var edges = new ArrayList<WorkflowGraphEdge>();
        for (int index = 0; index < nodes.size() - 1; index++) {
            edges.add(new WorkflowGraphEdge("edge" + index, nodes.get(index).nodeKey(), index == 0 ? "done" : "yes",
                    nodes.get(index + 1).nodeKey(), index == 0 ? mapping : Map.of()));
        }
        return new WorkflowTemplate(id, app, tenant, "actual-flow", "Flow", WorkflowFlowMode.GRAPH, 7, WorkflowTemplateStatus.DRAFT,
                "scope", nodes, Map.of("nested", Map.of("kept", true)), new WorkflowGraphDefinition(edges, Map.of("limit", 20), Map.of("designer", List.of(1, 2))),
                Map.of(), null, "Description", null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowValidationFixtures"), java.time.Instant.EPOCH));
    }
    public static WorkflowTemplate nativeGraph(Long app, Long tenant, Long id) {
        return graph(app, tenant, id, List.of(node("gate", 10, WorkflowNodeType.CONDITION, condition(List.of(rule("r", 1))))), Map.of());
    }
    public static class RecordingExpressions implements ExpressionCompiler {
        public final List<ExpressionCompileRequest> ordinary = new ArrayList<>();
        public final List<ExpressionCompileRequest> validation = new ArrayList<>();
        public PublishedExpressionPlan compile(ExpressionCompileRequest request) { ordinary.add(request); return WorkflowConditionCompilerTest.plan(request); }
        public PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) { validation.add(request); return WorkflowConditionCompilerTest.plan(request); }
    }
}
