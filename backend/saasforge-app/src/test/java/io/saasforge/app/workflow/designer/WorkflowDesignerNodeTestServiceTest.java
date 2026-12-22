package io.saasforge.app.workflow.designer;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;
import java.util.Map;

import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.context;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.edge;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.node;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.nodes;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.request;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.template;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowDesignerNodeTestServiceTest {
    private final WorkflowTemplateManagementUseCase templates = mock(WorkflowTemplateManagementUseCase.class);
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final WorkflowDesignerAnalysisService analysis = new WorkflowDesignerAnalysisService(templates,
            new StaticListableBeanFactory().getBeanProvider(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class), List.of(), mapper);
    private final WorkflowDesignerNodeTestService service = new WorkflowDesignerNodeTestService(analysis, mapper);

    @Test
    void evaluatesMappingFromDeclaredSourceWithoutAdvancingAWorkflow() {
        var mapping = new WorkflowGraphEdge("a", "start", "ok", "tool", Map.of("name", Map.of("source", "$.company.name", "required", true)));
        var template = template(11L, nodes(), List.of(mapping, edge("b", "tool", "end")));
        prepare(template);
        var result = service.test(context(11L), testRequest(template, "MAPPING", null, "a", Map.of("count", 2, "company", Map.of("name", "Example"))));
        assertThat(result.status()).isEqualTo("SUCCEEDED");
        assertThat(result.output()).containsExactlyEntriesOf(Map.of("name", "Example"));
        assertThat(result.jobId()).isNull();
    }

    @Test
    void endPreviewUsesActualTypedOutputEvaluationForEachApp() {
        for (Long app : List.of(11L, 22L)) {
            var end = node("end", "END", Map.of("end", Map.of("mode", "CUSTOM", "fields", List.of(
                    Map.of("name", "total", "type", "NUMBER", "source", "INPUT_FIELD", "path", "count"),
                    Map.of("name", "label", "type", "STRING", "source", "CONSTANT", "value", "done")))));
            var graph = template(app, List.of(nodes().getFirst(), end), List.of(edge("a", "start", "end")));
            prepare(graph);
            assertThat(analysis.inspect(context(app), request(graph)).response().nodes()).filteredOn(value -> value.nodeKey().equals("end"))
                    .singleElement().satisfies(value -> assertThat(value.testModes()).contains("SAMPLE_OUTPUT"));
            var output = service.test(context(app), testRequest(graph, "SAMPLE_OUTPUT", "end", null, Map.of("count", 42)));
            assertThat(output.status()).isEqualTo("SUCCEEDED");
            assertThat(output.output()).containsExactlyInAnyOrderEntriesOf(Map.of("total", 42, "label", "done"));
            assertThat(output.jobId()).isNull();
            assertThat(service.test(context(app), testRequest(graph, "SAMPLE_OUTPUT", "end", null, Map.of("count", "wrong"))).status())
                    .isEqualTo("FAILED");
            var pass = template(app, List.of(nodes().getFirst(), nodes().getLast()), List.of(edge("a", "start", "end")));
            prepare(pass);
            assertThat(service.test(context(app), testRequest(pass, "SAMPLE_OUTPUT", "end", null, Map.of("count", 42))).output())
                    .containsExactlyEntriesOf(Map.of("count", 42));
        }
    }

    @Test
    void endPreviewRejectsUndeclaredInputReferenceEvenWhenSampleContainsIt() {
        var end = node("end", "END", Map.of("end", Map.of("mode", "CUSTOM", "fields", List.of(
                Map.of("name", "total", "type", "NUMBER", "source", "INPUT_FIELD", "path", "missing")))));
        var graph = template(11L, List.of(nodes().getFirst(), end), List.of(edge("a", "start", "end")));
        prepare(graph);
        var output = service.test(context(11L), testRequest(graph, "SAMPLE_OUTPUT", "end", null, Map.of("missing", 42)));
        assertThat(output.status()).isEqualTo("FAILED");
        assertThat(output.output()).isEmpty();
        assertThat(output.diagnostics()).singleElement().satisfies(error -> assertThat(error.field()).isEqualTo("end"));
    }

    @Test
    void endPreviewReportsUnavailableInputContractAndAcceptsNullableConstants() {
        var end = node("end", "END", Map.of("end", Map.of("mode", "CUSTOM", "fields", List.of(
                Map.of("name", "total", "type", "NUMBER", "source", "INPUT_FIELD", "path", "count")))));
        var unavailable = template(11L, List.of(nodes().getFirst(), nodes().get(1), end),
                List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
        prepare(unavailable);
        assertThat(service.test(context(11L), testRequest(unavailable, "SAMPLE_OUTPUT", "end", null, Map.of("count", 42))).status())
                .isEqualTo("UNSUPPORTED");
        Map<String, Object> nullable = new java.util.LinkedHashMap<>(Map.of("name", "note", "type", "STRING", "nullable", true, "source", "CONSTANT"));
        nullable.put("value", null);
        var constant = template(11L, List.of(nodes().getFirst(), node("end", "END",
                Map.of("end", Map.of("mode", "CUSTOM", "fields", List.of(nullable))))), List.of(edge("a", "start", "end")));
        prepare(constant);
        var result = service.test(context(11L), testRequest(constant, "SAMPLE_OUTPUT", "end", null, Map.of()));
        assertThat(result.status()).isEqualTo("SUCCEEDED");
        assertThat(result.output()).containsEntry("note", null);
    }

    @Test
    void argumentBindingsUseExactTopLevelKeysAndMissingNestedKeyFails() {
        var tool = node("tool", "TOOL", Map.of("arguments", Map.of("fixed", 1), "argumentRefs", Map.of("value", "count")));
        var template = template(11L, List.of(nodes().getFirst(), tool, nodes().getLast()), List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
        prepare(template);
        assertThat(service.test(context(11L), testRequest(template, "ARGUMENTS", "tool", null, Map.of("count", 2))).output())
                .containsExactlyInAnyOrderEntriesOf(Map.of("fixed", 1, "value", 2));
        var nested = node("tool", "TOOL", Map.of("argumentRefs", Map.of("value", "company.name")));
        var changed = template(11L, List.of(nodes().getFirst(), nested, nodes().getLast()), template.graphDefinition().edges());
        prepare(changed);
        var result = service.test(context(11L), testRequest(changed, "ARGUMENTS", "tool", null, Map.of("company", Map.of("name", "Example"))));
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.output()).isEmpty();
    }

    @Test
    void conditionAndToolExecutionStayExplicitlyUnsupported() {
        var template = template(11L, nodes(), List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
        prepare(template);
        var result = service.test(context(11L), testRequest(template, "TOOL", "tool", null, Map.of()));
        assertThat(result.status()).isEqualTo("UNSUPPORTED");
        assertThat(result.unavailableReason()).isNotBlank();
        assertThat(result.jobId()).isNull();
    }

    @Test
    void mappingFromAnUnavailableProducerReturnsUnsupportedWithoutRuntimeFailure() {
        var form = node("tool", "FORM", Map.of("form", Map.of("formCode", "business-form")));
        var template = template(11L, List.of(nodes().getFirst(), form, nodes().getLast()), List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
        prepare(template);
        var result = service.test(context(11L), testRequest(template, "MAPPING", null, "b", Map.of()));
        assertThat(result.status()).isEqualTo("UNSUPPORTED");
    }

    @Test
    void validatesResolvedArgumentsAgainstTheRegisteredSchema() throws Exception {
        var tools = mock(WorkflowDesignerToolContracts.class);
        var version = mock(io.saasforge.agent.core.capability.AgentCapabilityVersion.class);
        when(version.inputSchema()).thenReturn(mapper.readTree("{\"type\":\"object\",\"properties\":{\"count\":{\"type\":\"integer\",\"minimum\":1}},\"required\":[\"count\"],\"additionalProperties\":false}"));
        when(tools.version("tool")).thenReturn(version);
        var inspection = mock(WorkflowDesignerAnalysisService.class);
        var template = template(11L, List.of(nodes().getFirst(), node("tool", "TOOL", Map.of("argumentRefs", Map.of("count", "count"))),
                nodes().getLast()), List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
        var response = new WorkflowDesignerAnalysisResponse(801L, "flow", 1, "sha256:" + "a".repeat(64), "sha256:b", false,
                "WORKFLOW_NATIVE_CONDITION_UNAVAILABLE", List.of(), List.of(), List.of());
        when(inspection.inspect(any(), any())).thenReturn(new WorkflowDesignerAnalysisService.Analysis(template, null, tools, response));
        var checked = new WorkflowDesignerNodeTestService(inspection, mapper);
        var result = checked.test(context(11L), testRequest(template, "ARGUMENTS", "tool", null, Map.of("count", "wrong")));
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.diagnostics()).singleElement().satisfies(error -> assertThat(error.field()).isEqualTo("arguments"));
        assertThat(result.diagnostics().getFirst().jsonPointer()).isEqualTo("/arguments/count");
        assertThat(checked.test(context(11L), testRequest(template, "ARGUMENTS", "tool", null, Map.of("count", 2))).status()).isEqualTo("SUCCEEDED");
        assertThat(checked.test(context(11L), testRequest(template, "ARGUMENTS", "tool", null, Map.of("count", 0))).status()).isEqualTo("FAILED");
        when(version.inputSchema()).thenReturn(mapper.readTree("{\"$ref\":\"https://example.invalid/schema\"}"));
        assertThat(checked.test(context(11L), testRequest(template, "ARGUMENTS", "tool", null, Map.of("count", 2))).status()).isEqualTo("UNSUPPORTED");
    }

    private void prepare(WorkflowTemplate template) {
        when(templates.get(any(), org.mockito.ArgumentMatchers.eq("flow"), org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.eq(io.saasforge.metadata.MetadataScope.TENANT))).thenReturn(template);
        when(templates.validateDraft(any(), any(WorkflowTemplate.class))).thenReturn(WorkflowTemplateValidationResult.success());
    }

    private static WorkflowDesignerNodeTestRequest testRequest(WorkflowTemplate template, String mode, String nodeKey, String edgeKey, Map<String, Object> input) {
        return new WorkflowDesignerNodeTestRequest("flow", 1, request(template).draft(), mode, nodeKey, edgeKey, input, null);
    }
}
