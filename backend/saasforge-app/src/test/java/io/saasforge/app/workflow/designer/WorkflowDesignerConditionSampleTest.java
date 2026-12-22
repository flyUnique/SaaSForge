package io.saasforge.app.workflow.designer;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.expression.aviator.autoconfigure.AviatorExpressionProviderAutoConfiguration;
import io.saasforge.expression.aviator.autoconfigure.ExpressionRuntimeAutoConfiguration;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.WorkflowConditionBuilderCompiler;
import io.saasforge.workflow.core.condition.WorkflowConditionCompiler;
import io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.runtime.WorkflowNativeConditionEvaluator;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Map;

import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.context;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.node;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.nodes;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.request;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.template;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowDesignerConditionSampleTest {
    @Test
    void samplesAndPublishedConditionsUseTheSameRealProviderAndSelectTheSamePortsForTwoApps() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AviatorExpressionProviderAutoConfiguration.class, ExpressionRuntimeAutoConfiguration.class))

                .run(expressions -> {
                    assertThat(expressions).hasNotFailed();
                    var beans = new StaticListableBeanFactory();
                    var mapper = new tools.jackson.databind.json.JsonMapper();
                    var templates = mock(WorkflowTemplateManagementUseCase.class);
                    var compiler = new WorkflowConditionCompiler(new WorkflowConditionConfigCodec(), new WorkflowConditionBuilderCompiler(),
                            expressions.getBean(ExpressionProviderDescriptorResolver.class), expressions.getBean(ExpressionCompiler.class), new WorkflowTemplateContentHasher());
                    var evaluator = new WorkflowNativeConditionEvaluator(expressions.getBean(ExpressionEvaluator.class));
                    beans.addBean("native", evaluator);
                    beans.addBean("conditions", compiler);
                    var capabilities = mock(WorkflowDesignerRuntimeCapabilities.class);
                    when(capabilities.nativeConditionAvailable()).thenReturn(true);
                    when(capabilities.graphRuntimeAvailable()).thenReturn(true);
                    beans.addBean("capabilities", capabilities);
                    var analysis = new WorkflowDesignerAnalysisService(templates,
                            beans.getBeanProvider(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class), List.of(), mapper, null,
                            beans.getBeanProvider(WorkflowDesignerRuntimeCapabilities.class));
                    var samples = new WorkflowDesignerNodeTestService(analysis, mapper, null,
                            beans.getBeanProvider(WorkflowConditionCompiler.class), beans.getBeanProvider(WorkflowNativeConditionEvaluator.class));
                    for (Long app : List.of(11L, 22L)) {
                        var condition = node("gate", "CONDITION", Map.of("condition", Map.of("schemaVersion", 1, "mode", "EXCLUSIVE", "defaultPort", "false",
                                "rules", List.of(Map.of("ruleKey", "large", "portKey", "true", "priority", 1, "authoringMode", "BUILDER",
                                        "expression", Map.of("providerCode", "AVIATOR", "providerContractVersion", "1", "dialectVersion", "SAFE_V1"),
                                        "builderDefinition", Map.of("field", "input.count", "operator", "GREATER_THAN", "value", 5))))));
                        var edges = List.of(new WorkflowGraphEdge("a", "start", "ok", "gate", Map.of()),
                                new WorkflowGraphEdge("b", "gate", "true", "end", Map.of()), new WorkflowGraphEdge("c", "gate", "false", "no", Map.of()));
                        var graph = template(app, List.of(nodes().getFirst(), condition, nodes().getLast(), node("no", "END", Map.of())), edges);
                        when(templates.get(context(app), "flow", 1, io.saasforge.metadata.MetadataScope.TENANT)).thenReturn(graph);
                        when(templates.validateDraft(any(), any(WorkflowTemplate.class))).thenReturn(WorkflowTemplateValidationResult.success());
                        var inspected = analysis.inspect(context(app), request(graph));
                        assertThat(inspected.response().nativeConditionAvailable()).isTrue();
                        var publishedPlan = compiler.compileForPublish(graph, condition, edges.stream().filter(edge -> edge.sourceNodeKey().equals("gate")).toList(),
                                WorkflowDesignerAnalysisService.input(inspected.index(), "gate"));
                        for (int count : List.of(2, 8)) {
                            Map<String, Object> input = Map.of("count", count, "company", Map.of("name", "Example"));
                            var result = samples.test(context(app), new WorkflowDesignerNodeTestRequest("flow", 1, request(graph).draft(), "CONDITION", "gate", null, input, null));
                            assertThat(result.status()).isEqualTo("SUCCEEDED");
                            assertThat(result.jobId()).isNull();
                            assertThat(result.selectedPorts()).containsExactly(count > 5 ? "true" : "false")
                                    .isEqualTo(evaluator.evaluate(graph, "gate", publishedPlan, input, inspected.response().authoringDigest()));
                        }
                        var invalid = samples.test(context(app), new WorkflowDesignerNodeTestRequest("flow", 1, request(graph).draft(),
                                "CONDITION", "gate", null, Map.of("count", "invalid"), null));
                        assertThat(invalid.status()).isEqualTo("FAILED");
                        assertThat(invalid.selectedPorts()).isEmpty();
                        assertThat(invalid.diagnostics()).singleElement().satisfies(error -> assertThat(error.field()).isEqualTo("condition"));
                    }
                });
    }
}
