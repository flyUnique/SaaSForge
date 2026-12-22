package io.saasforge.workflow.core.template;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.condition.WorkflowConditionProblem;
import io.saasforge.workflow.core.graph.WorkflowEdgeInputMappingValidationException;
import io.saasforge.workflow.core.graph.WorkflowGraphDiagnostic;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowGraphValidationException;

import java.util.List;

/** Projects closed workflow facts only. Never inspects external exceptions or their messages. */
public final class WorkflowTemplateDiagnosticMapper {
    private WorkflowTemplateDiagnosticMapper() { }

    public static WorkflowTemplateValidationResult.Error topology(WorkflowGraphValidationException failure) {
        var diagnostic = failure.diagnostic();
        return new WorkflowTemplateValidationResult.Error("WORKFLOW_TEMPLATE_INVALID", diagnostic.kind().message(),
                diagnostic.nodeKey(), diagnostic.edgeKey(), diagnostic.kind().field());
    }

    public static List<WorkflowTemplateValidationResult.Error> condition(WorkflowNodeTemplate node, int index,
            List<WorkflowConditionProblem> problems) {
        return problems.stream().map(problem -> new WorkflowTemplateValidationResult.Error(problem.code().wireCode(),
                problem.code().safeMessage(), WorkflowGraphDiagnostic.safeIdentity(node.nodeKey()), null, problem.field().wireLabel(),
                problem.ruleKey(), conditionRoot(index) + problem.relativePointer(), problem.line(), problem.column())).toList();
    }

    public static List<WorkflowTemplateValidationResult.Error> mapping(WorkflowGraphEdge edge, int index,
            List<WorkflowEdgeInputMappingValidationException.Problem> problems) {
        return problems.stream().map(problem -> new WorkflowTemplateValidationResult.Error(problem.code(), problem.message(),
                WorkflowGraphDiagnostic.safeIdentity(edge.targetNodeKey()), WorkflowGraphDiagnostic.safeIdentity(edge.edgeKey()),
                problem.field(), null, mappingRoot(index) + (problem.validTargetPath() == null ? "" : "/" + escape(problem.validTargetPath())), null, null)).toList();
    }

    public static WorkflowTemplateValidationResult.Error schemaUnavailable(String nodeKey, String edgeKey, String field, String pointer) {
        return new WorkflowTemplateValidationResult.Error("WORKFLOW_DATA_SCHEMA_UNAVAILABLE", "Workflow data schema is unavailable",
                WorkflowGraphDiagnostic.safeIdentity(nodeKey), WorkflowGraphDiagnostic.safeIdentity(edgeKey), field, null, pointer, null, null);
    }

    public static WorkflowTemplateValidationResult.Error internal(String nodeKey, String edgeKey, String field, String pointer) {
        var code = WorkflowConditionProblem.Code.WORKFLOW_EXPRESSION_INTERNAL_ERROR;
        return new WorkflowTemplateValidationResult.Error(code.wireCode(), code.safeMessage(), WorkflowGraphDiagnostic.safeIdentity(nodeKey),
                WorkflowGraphDiagnostic.safeIdentity(edgeKey), field, null, pointer, null, null);
    }

    public static WorkflowTemplateValidationResult.Error identityRequired() {
        return new WorkflowTemplateValidationResult.Error("WORKFLOW_TEMPLATE_VALIDATION_IDENTITY_REQUIRED",
                "Workflow draft identity is required for validation", null, null, "template");
    }

    public static String conditionRoot(int index) { return "/nodes/" + index + "/config/condition"; }
    public static String mappingRoot(int index) { return "/graphDefinition/edges/" + index + "/inputMapping"; }
    private static String escape(String value) { return value.replace("~", "~0").replace("/", "~1"); }
}
