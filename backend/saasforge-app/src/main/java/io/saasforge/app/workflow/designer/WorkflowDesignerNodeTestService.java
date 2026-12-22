package io.saasforge.app.workflow.designer;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.workflow.execution.WorkflowNodeArgumentResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.graph.WorkflowEdgeInputMappingCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import io.saasforge.workflow.core.condition.WorkflowConditionCompiler;
import io.saasforge.workflow.core.runtime.WorkflowNativeConditionEvaluator;

import java.util.List;
import java.util.Map;

@Service
public class WorkflowDesignerNodeTestService {
    private final WorkflowDesignerAnalysisService analysis;
    private final ObjectMapper mapper;
    private final WorkflowDesignerToolTestService toolTests;
    private final WorkflowConditionCompiler conditions;
    private final WorkflowNativeConditionEvaluator evaluator;

    public WorkflowDesignerNodeTestService(WorkflowDesignerAnalysisService analysis, ObjectMapper mapper) {
        this(analysis, mapper, null);
    }

    public WorkflowDesignerNodeTestService(WorkflowDesignerAnalysisService analysis, ObjectMapper mapper, WorkflowDesignerToolTestService toolTests) {
        this(analysis, mapper, toolTests, null, null);
    }

    @Autowired
    public WorkflowDesignerNodeTestService(WorkflowDesignerAnalysisService analysis, ObjectMapper mapper,
            WorkflowDesignerToolTestService toolTests, ObjectProvider<WorkflowConditionCompiler> conditions,
            ObjectProvider<WorkflowNativeConditionEvaluator> evaluator) {
        this.conditions = conditions == null ? null : conditions.getIfAvailable();
        this.evaluator = evaluator == null ? null : evaluator.getIfAvailable();
        this.analysis = analysis;
        this.mapper = mapper;
        this.toolTests = toolTests;
    }

    public WorkflowDesignerNodeTestResponse get(SecurityContext context, Long jobId) {
        if (toolTests == null) { throw new io.saasforge.app.web.exception.ResourceNotFoundException("Workflow sample not found"); }
        return toolTests.get(context, jobId);
    }

    public WorkflowDesignerNodeTestResponse test(SecurityContext context, WorkflowDesignerNodeTestRequest request) {
        if (new WorkflowTemplateContentHasher().canonicalJsonBytes(request.sampleInput()).length > 65536) {
            throw new IllegalArgumentException("Workflow sample exceeds 64 KiB");
        }
        var inspected = analysis.inspect(context, request.analysisRequest());
        try {
            if (request.mode().equals("MAPPING")) {
                var edge = inspected.snapshot().graphDefinition().edges().stream().filter(value -> value.edgeKey().equals(request.edgeKey()))
                        .findFirst().orElseThrow(() -> new IllegalArgumentException("Sample edge is unavailable"));
                if (inspected.index() == null) { return unsupported(request, inspected, "WORKFLOW_DATA_SCHEMA_UNAVAILABLE"); }
                var contracts = inspected.index().requireEdge(inspected.index().owner(), inspected.response().authoringDigest(), edge);
                var mapping = new WorkflowEdgeInputMappingCompiler(List.of()).compile(edge, contracts);
                return response(request, inspected, "SUCCEEDED", io.saasforge.workflow.core.graph.WorkflowDataValues.map(mapping, request.sampleInput()), List.of(), null);
            }
            var node = inspected.snapshot().nodes().stream().filter(value -> value.nodeKey().equals(request.nodeKey())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Sample node is unavailable"));
            if (request.mode().equals("CONDITION") && (node.nodeType() == WorkflowNodeType.CONDITION || node.nodeType() == WorkflowNodeType.LOOP)) {
                if (conditions == null || evaluator == null || !inspected.response().nativeConditionAvailable()) {
                    return unsupported(request, inspected, WorkflowDesignerAnalysisService.NATIVE_UNAVAILABLE);
                }
                var inputSchema = WorkflowDesignerAnalysisService.input(inspected.index(), node.nodeKey());
                if (inputSchema == null) { return unsupported(request, inspected, WorkflowDesignerAnalysisService.UNAVAILABLE); }
                var outgoing = inspected.snapshot().graphDefinition().edges().stream()
                        .filter(edge -> edge.sourceNodeKey().equals(node.nodeKey())).toList();
                var plan = conditions.compile(inspected.snapshot(), node, outgoing, inputSchema,
                        io.saasforge.workflow.core.condition.WorkflowExpressionCompileMode.VALIDATION, inspected.response().authoringDigest());
                var ports = evaluator.evaluateValidation(inspected.snapshot(), node.nodeKey(), plan, request.sampleInput(), inspected.response().authoringDigest());
                return new WorkflowDesignerNodeTestResponse(request.mode(), "SUCCEEDED", inspected.snapshot().id(), inspected.response().authoringDigest(),
                        node.nodeKey(), null, null, Map.of(), ports, List.of(), null);
            }
            if (request.mode().equals("ARGUMENTS") && node.nodeType() == WorkflowNodeType.TOOL) {
                var arguments = WorkflowNodeArgumentResolver.resolve(node.config(), request.sampleInput(), mapper);
                var errors = WorkflowDesignerArgumentValidator.validate(node.nodeKey(), inspected.tools().version(node.nodeKey()), arguments);
                if (!errors.isEmpty()) { return response(request, inspected, "FAILED", Map.of(), errors, null); }
                Map<String, Object> output = mapper.convertValue(arguments, new TypeReference<>() { });
                return response(request, inspected, "SUCCEEDED", output, List.of(), null);
            }
            if (request.mode().equals("TOOL") && node.nodeType() == WorkflowNodeType.TOOL && toolTests != null
                    && toolTests.supported(context, inspected.tools().version(node.nodeKey()))) {
                Map<String, Object> arguments = mapper.convertValue(WorkflowNodeArgumentResolver.resolve(node.config(), request.sampleInput(), mapper), new TypeReference<>() { });
                var errors = WorkflowDesignerArgumentValidator.validate(node.nodeKey(), inspected.tools().version(node.nodeKey()), mapper.valueToTree(arguments));
                if (!errors.isEmpty()) { return response(request, inspected, "FAILED", Map.of(), errors, null); }
                return toolTests.submit(context, inspected.tools().version(node.nodeKey()), inspected.snapshot().id(),
                        inspected.response().authoringDigest(), node.nodeKey(), arguments, request.idempotencyKey());
            }
            if (request.mode().equals("SAMPLE_OUTPUT") && node.nodeType() == WorkflowNodeType.END) {
                var end = io.saasforge.workflow.core.graph.WorkflowEndConfig.parse(node.config());
                if (end.requiresInputContract()) {
                    var input = WorkflowDesignerAnalysisService.input(inspected.index(), node.nodeKey());
                    if (input == null) { return unsupported(request, inspected, WorkflowDesignerAnalysisService.UNAVAILABLE); }
                    end.validateInputContract(input);
                }
                return response(request, inspected, "SUCCEEDED", end.evaluate(request.sampleInput()), List.of(), null);
            }
            if (request.mode().equals("SAMPLE_OUTPUT") && (node.nodeType() == WorkflowNodeType.FORM || node.nodeType() == WorkflowNodeType.APPROVAL)) {
                return response(request, inspected, "SUCCEEDED", request.sampleInput(), List.of(), null);
            }
            return unsupported(request, inspected, node.nodeType() == WorkflowNodeType.CONDITION
                    ? "WORKFLOW_NATIVE_CONDITION_UNAVAILABLE" : "WORKFLOW_TOOL_TEST_EXECUTION_UNAVAILABLE");
        } catch (io.saasforge.workflow.core.condition.WorkflowConditionValidationException exception) {
            var node = inspected.snapshot().nodes().stream().filter(value -> value.nodeKey().equals(request.nodeKey())).findFirst().orElseThrow();
            var diagnostics = io.saasforge.workflow.core.template.WorkflowTemplateDiagnosticMapper.condition(node,
                    inspected.snapshot().nodes().indexOf(node), exception.problems());
            return response(request, inspected, "FAILED", Map.of(), diagnostics, null);
        } catch (io.saasforge.expression.error.ExpressionException exception) {
            return response(request, inspected, "FAILED", Map.of(), List.of(new WorkflowTemplateValidationResult.Error(
                    "WORKFLOW_SAMPLE_INPUT_INVALID", "Sample condition could not be evaluated with the declared input contract",
                    request.nodeKey(), null, "condition")), null);
        } catch (io.saasforge.workflow.core.graph.WorkflowDataSchemaUnavailableException exception) {
            return unsupported(request, inspected, "WORKFLOW_DATA_SCHEMA_UNAVAILABLE");
        } catch (IllegalArgumentException exception) {
            var diagnostic = new WorkflowTemplateValidationResult.Error("WORKFLOW_SAMPLE_INPUT_INVALID",
                    "Sample input does not match the selected node or mapping contract", request.nodeKey(), request.edgeKey(),
                    request.mode().equals("MAPPING") ? "inputMapping" : request.mode().equals("CONDITION") ? "condition" : request.mode().equals("SAMPLE_OUTPUT") ? "end" : "arguments");
            return response(request, inspected, "FAILED", Map.of(), List.of(diagnostic), null);
        }
    }

    private WorkflowDesignerNodeTestResponse unsupported(WorkflowDesignerNodeTestRequest request,
            WorkflowDesignerAnalysisService.Analysis inspected, String reason) {
        return response(request, inspected, "UNSUPPORTED", Map.of(), List.of(), reason);
    }

    private WorkflowDesignerNodeTestResponse response(WorkflowDesignerNodeTestRequest request,
            WorkflowDesignerAnalysisService.Analysis inspected, String status, Map<String, Object> output,
            List<WorkflowTemplateValidationResult.Error> diagnostics, String reason) {
        return new WorkflowDesignerNodeTestResponse(request.mode(), status, inspected.snapshot().id(), inspected.response().authoringDigest(),
                request.nodeKey(), request.edgeKey(), null, output, List.of(), diagnostics, reason);
    }
}
