package io.saasforge.workflow.autoconfigure;

import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.condition.WorkflowConditionBuilderCompiler;
import io.saasforge.workflow.core.condition.WorkflowConditionCompiler;
import io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest;
import io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec;
import io.saasforge.workflow.core.graph.WorkflowEdgeInputMappingCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeDataContract;
import io.saasforge.workflow.core.graph.WorkflowNodeDataContractResolver;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.core.template.WorkflowTemplateManagementService;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.core.template.WorkflowValidationFixtures.RecordingExpressions;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeDataContractProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.SCHEMA;
import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.graph;
import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.nativeGraph;
import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WorkflowValidationAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WorkflowRuntimeAutoConfiguration.class))
            .withUserConfiguration(WorkflowReleaseAutoConfigurationTest.TransactionConfiguration.class)
            .withBean(WorkflowTemplateRepository.class, InMemoryWorkflowTemplateRepository::new)
            .withBean(WorkflowInstanceRepository.class, InMemoryWorkflowInstanceRepository::new)
            .withBean(WorkflowTemplateTransitionValidator.class, () -> mock(WorkflowTemplateTransitionValidator.class))
            .withBean(PlatformTransactionManager.class, io.saasforge.workflow.adapter.transaction.WorkflowReleaseTransactionFixtures.RecordingTransactionManager::new);

    @ParameterizedTest(name = "capability mask {0}")
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6, 7})
    void absentPartialAndFullCapabilitiesAffectOnlyNativeValidation(int mask) {
        var configured = runner;
        var expression = new RecordingExpressions();
        if ((mask & 1) != 0) { configured = configured.withBean(WorkflowNodeDataContractProvider.class, () -> request -> Optional.of(new WorkflowNodeDataContract(SCHEMA, Map.of()))); }
        if ((mask & 2) != 0) { configured = configured.withBean(ExpressionProviderDescriptorResolver.class, () -> coordinates -> WorkflowConditionCompilerTest.DESCRIPTOR); }
        if ((mask & 4) != 0) { configured = configured.withBean(ExpressionCompiler.class, () -> expression); }
        configured.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(WorkflowGraphReleaseCompiler.class).hasSingleBean(WorkflowConditionCompiler.class)
                    .hasSingleBean(WorkflowNodeDataContractResolver.class).hasSingleBean(WorkflowTemplateManagementUseCase.class);
            var service = context.getBean(WorkflowTemplateManagementService.class);
            var result = service.validateDraft(security(), nativeGraph(22L, 31L, null));
            if (mask == 7) { assertThat(result.valid()).isTrue(); assertThat(expression.validation).hasSize(1); }
            else { assertThat(result.errors()).extracting(WorkflowTemplateValidationResult.Error::code).containsExactly(
                    (mask & 1) == 0 ? "WORKFLOW_DATA_SCHEMA_UNAVAILABLE" : "WORKFLOW_EXPRESSION_PROVIDER_UNAVAILABLE"); }
            assertThat(expression.ordinary).isEmpty();
            var legacy = graph(22L, 31L, null, List.of(node("legacy", 10, WorkflowNodeType.CONDITION, Map.of("conditionKey", "old"))), Map.of("old", "ignored"));
            assertThat(service.validateDraft(security(), legacy).errors()).extracting(WorkflowTemplateValidationResult.Error::code)
                    .contains("WORKFLOW_CONDITION_CONFIG_INVALID", "WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID");
            var sequential = service.createDraft(new CreateWorkflowTemplateDraftCommand(security(), io.saasforge.metadata.MetadataScope.TENANT, "seq", "Seq", WorkflowFlowMode.GRAPH,
                    List.of(node("start", 0, WorkflowNodeType.START, Map.of()), node("end", 99, WorkflowNodeType.END, Map.of())),
                    new io.saasforge.workflow.core.graph.WorkflowGraphDefinition(List.of(new io.saasforge.workflow.core.graph.WorkflowGraphEdge("finish", "start", "done", "end", Map.of())), Map.of(), Map.of())));
            assertThat(sequential.flowMode()).isEqualTo(WorkflowFlowMode.GRAPH);
            assertThat(service.validateDraft(security(), sequential).valid()).isTrue();
            assertThat(service.publish(security(), "seq", 1, io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(service.get(security(), "seq", 1, io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(service.get(security(), "seq", 1, io.saasforge.metadata.MetadataScope.TENANT))).publishedAt()).isNotNull();
            assertThat(context.getBeansOfType(ExpressionCompiler.class)).hasSize((mask & 4) == 0 ? 0 : 1);
            assertThat(context.getBeansOfType(ExpressionProviderDescriptorResolver.class)).hasSize((mask & 2) == 0 ? 0 : 1);
        });
    }

    @Test
    void incompleteGraphSaveAndEditNeverInvokeInstalledCapabilities() {
        runner.withBean(WorkflowNodeDataContractProvider.class, () -> request -> { throw new AssertionError("no draft data lookup"); })
                .withBean(ExpressionProviderDescriptorResolver.class, () -> coordinates -> { throw new AssertionError("no draft profile lookup"); })
                .withBean(ExpressionCompiler.class, () -> new ExpressionCompiler() {
                    public PublishedExpressionPlan compile(ExpressionCompileRequest request) { throw new AssertionError("no draft compile"); }
                    public PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) { throw new AssertionError("no draft validation compile"); }
                }).run(context -> {
                    var service = context.getBean(WorkflowTemplateManagementService.class);
                    var incomplete = List.of(node("gate", 0, WorkflowNodeType.CONDITION, Map.of("condition", Map.of("schemaVersion", 1))));
                    var saved = service.createDraft(new CreateWorkflowTemplateDraftCommand(security(), io.saasforge.metadata.MetadataScope.TENANT, "incomplete", "Draft",
                            WorkflowFlowMode.GRAPH, incomplete, io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty()));
                    assertThat(saved.nodes()).isEqualTo(incomplete);
                    var edited = service.updateDraft(new io.saasforge.workflow.core.template.UpdateWorkflowTemplateDraftCommand(security(), io.saasforge.metadata.MetadataScope.TENANT, "incomplete", 1, "Edited", List.of(), saved.graphDefinition(), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(saved), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(saved)));
                    assertThat(edited.nodes()).isEmpty();
                    assertThat(service.validateDraft(security(), edited).errors()).extracting(WorkflowTemplateValidationResult.Error::code)
                            .containsExactly("WORKFLOW_TEMPLATE_INVALID");
                });
    }

    @Test
    void customMechanismsRemainTheInstalledInstancesAndAreUsedForValidation() {
        var hasher = new WorkflowTemplateContentHasher();
        var codec = new WorkflowConditionConfigCodec();
        var builder = new WorkflowConditionBuilderCompiler();
        var topology = new WorkflowGraphCompiler();
        var contracts = new WorkflowNodeDataContractResolver(List.of(request -> Optional.of(new WorkflowNodeDataContract(SCHEMA, Map.of()))));
        var mapping = new WorkflowEdgeInputMappingCompiler(contracts);
        var expressions = new RecordingExpressions();
        var conditions = new WorkflowConditionCompiler(codec, builder, c -> WorkflowConditionCompilerTest.DESCRIPTOR, expressions, hasher);
        var release = new WorkflowGraphReleaseCompiler(topology, codec, conditions, mapping, contracts, hasher);
        runner.withBean(WorkflowTemplateContentHasher.class, () -> hasher)
                .withBean(WorkflowConditionConfigCodec.class, () -> codec)
                .withBean(WorkflowConditionBuilderCompiler.class, () -> builder)
                .withBean(WorkflowGraphCompiler.class, () -> topology)
                .withBean(WorkflowNodeDataContractResolver.class, () -> contracts)
                .withBean(WorkflowEdgeInputMappingCompiler.class, () -> mapping)
                .withBean(WorkflowConditionCompiler.class, () -> conditions)
                .withBean(WorkflowGraphReleaseCompiler.class, () -> release)
                .run(context -> {
                    for (Object mechanism : List.of(hasher, codec, builder, topology, contracts, mapping, conditions, release)) {
                        assertThat(context.getBean(mechanism.getClass())).isSameAs(mechanism);
                        assertThat(context.getBeansOfType(mechanism.getClass())).hasSize(1);
                    }
                    var service = context.getBean(WorkflowTemplateManagementUseCase.class);
                    assertThat(service.validateDraft(security(), nativeGraph(22L, 31L, null)).valid()).isTrue();
                    assertThat(expressions.validation).hasSize(1);
                });
    }

    static SecurityContext security() {
        return new SecurityContext(new TenantContext(31L, "tenant", "BUSINESS", "Tenant", 1), new AppContext(22L, "app", "App", 1),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 77L, "Tester", "INTERNAL"), Set.of(), Set.of(), List.of(), null);
    }
}
