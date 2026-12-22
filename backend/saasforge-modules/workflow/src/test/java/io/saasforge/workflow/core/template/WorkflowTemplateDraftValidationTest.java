package io.saasforge.workflow.core.template;

import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.adapter.registry.DefaultWorkflowFormHandlerRegistry;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest;
import io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.graph.WorkflowEdgeInputMappingCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeDataContractResolver;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeDataContractProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.Optional;

import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.nativeGraph;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class WorkflowTemplateDraftValidationTest {
    private final WorkflowTemplateRepository repository = mock(WorkflowTemplateRepository.class);
    private final WorkflowTemplateManagementService service = WorkflowReleaseFixtures.configured(repository,
            new DefaultWorkflowFormHandlerRegistry(List.of()), new WorkflowFormSchemaValidator(), Clock.systemUTC());
    private final ExpressionCompiler expressions = mock(ExpressionCompiler.class);
    private final ExpressionProviderDescriptorResolver descriptors = mock(ExpressionProviderDescriptorResolver.class);
    private final WorkflowNodeDataContractProvider provider = mock(WorkflowNodeDataContractProvider.class);

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void bothGraphValidationOverloadsRejectMalformedFormContracts(boolean fullSnapshot, boolean malformedAction) {
        var snapshot = formGraph(malformedAction ? Map.of("actions", "not-an-array") : Map.of(),
                malformedAction ? Map.of() : Map.of("form", Map.of("formCode", "broken")), false);
        var guarded = guardedService();
        var result = fullSnapshot ? guarded.validateDraft(WorkflowTemplateSnapshotTest.context(), snapshot)
                : guarded.validateDraft(createCommand(snapshot));
        assertGraphStructureInvalid(result);
        verifyNoInteractions(repository, provider, descriptors, expressions);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nativeFullSnapshotFormGuardPrecedesCapabilitiesWhileCreateStillRequiresIdentity(boolean malformedAction) {
        var snapshot = formGraph(malformedAction ? Map.of("actions", "not-an-array") : Map.of(),
                malformedAction ? Map.of() : Map.of("form", Map.of("formCode", "broken")), true);
        var guarded = guardedService();
        assertGraphStructureInvalid(guarded.validateDraft(WorkflowTemplateSnapshotTest.context(), snapshot));
        assertThat(guarded.validateDraft(createCommand(snapshot)).errors()).containsExactly(
                new WorkflowTemplateValidationResult.Error("WORKFLOW_TEMPLATE_VALIDATION_IDENTITY_REQUIRED",
                        "Workflow draft identity is required for validation", null, null, "template"));
        verifyNoInteractions(repository, provider, descriptors, expressions);
    }

    @ParameterizedTest
    @ValueSource(strings = {"nextRules", "actionSchema", "config", "extension", "inputMapping", "limits", "designerPayload", "templateConfig"})
    void graphValidationRejectsUnsafeJsonBeforeCapabilitiesAcrossAuthoringLocations(String location) {
        Map<String, Object> deep = Map.of("leaf", true);
        for (int index = 0; index < 70; index++) { deep = Map.of("nested", deep); }
        var guarded = guardedService();
        for (Object unsafe : List.of(new Object(), Double.NaN, deep)) {
            for (boolean nativeCondition : new boolean[]{false, true}) {
                var snapshot = withUnsafeJson(formGraph(Map.of(), Map.of(), nativeCondition), location, unsafe);
                assertGraphStructureInvalid(guarded.validateDraft(WorkflowTemplateSnapshotTest.context(), snapshot));
                if (!location.equals("templateConfig")) {
                    var result = guarded.validateDraft(createCommand(snapshot));
                    if (nativeCondition) {
                        assertThat(result.errors()).containsExactly(new WorkflowTemplateValidationResult.Error(
                                "WORKFLOW_TEMPLATE_VALIDATION_IDENTITY_REQUIRED", "Workflow draft identity is required for validation", null, null, "template"));
                    } else {
                        assertGraphStructureInvalid(result);
                    }
                }
            }
        }
        verifyNoInteractions(repository, provider, descriptors, expressions);
    }

    @Test
    void graphValidationDoesNotApplySequentialSortOrNextRuleRestrictions() {
        var snapshot = formGraph(Map.of(), Map.of(), false);
        var nodes = snapshot.nodes().stream().map(node -> new WorkflowNodeTemplate(node.nodeKey(), node.nodeName(), node.nodeType(), node.ownerType(),
                node.viewCode(), 0, node.required(), Map.of("nextNodeKey", "not-a-graph-edge"), node.actionSchema(), node.config(), node.extension())).toList();
        snapshot = new WorkflowTemplate(snapshot.id(), snapshot.appId(), snapshot.tenantId(), snapshot.flowCode(), snapshot.flowName(), snapshot.flowMode(),
                snapshot.version(), snapshot.status(), snapshot.serviceScope(), nodes, snapshot.templateConfig(), snapshot.graphDefinition(),
                snapshot.compiledPayload(), snapshot.contentHash(), snapshot.description(), snapshot.publishedAt(), snapshot.audit());
        assertThat(service.validateDraft(WorkflowTemplateSnapshotTest.context(), snapshot).valid()).isTrue();
        assertThat(service.validateDraft(createCommand(snapshot)).valid()).isTrue();
        verifyNoInteractions(repository);
    }

    private static void assertGraphStructureInvalid(WorkflowTemplateValidationResult result) {
        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).containsExactly(new WorkflowTemplateValidationResult.Error(
                "WORKFLOW_TEMPLATE_INVALID", "Workflow draft structure is invalid", null, null, "template"));
    }

    private WorkflowTemplateManagementService guardedService() {
        var hasher = new WorkflowTemplateContentHasher();
        var topology = new WorkflowGraphCompiler();
        var contracts = new WorkflowNodeDataContractResolver(List.of(provider));
        var release = new WorkflowGraphReleaseCompiler(topology, new WorkflowConditionConfigCodec(),
                WorkflowConditionCompilerTest.compiler(descriptors, expressions), new WorkflowEdgeInputMappingCompiler(contracts), contracts, hasher);
        return WorkflowReleaseFixtures.configured(repository, new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository(),
                new DefaultWorkflowFormHandlerRegistry(List.of()), new WorkflowFormSchemaValidator(), topology, release, hasher, Clock.systemUTC());
    }

    private static CreateWorkflowTemplateDraftCommand createCommand(WorkflowTemplate snapshot) {
        return new CreateWorkflowTemplateDraftCommand(WorkflowTemplateSnapshotTest.context(), io.saasforge.metadata.MetadataScope.TENANT, snapshot.flowCode(), snapshot.flowName(),
                snapshot.flowMode(), snapshot.nodes(), snapshot.graphDefinition());
    }

    private static WorkflowTemplate formGraph(Map<String, Object> actions, Map<String, Object> config, boolean nativeCondition) {
        var form = WorkflowValidationFixtures.node("form", 20, WorkflowNodeType.FORM, config);
        var authored = new ArrayList<WorkflowNodeTemplate>();
        authored.add(new WorkflowNodeTemplate(form.nodeKey(), form.nodeName(), form.nodeType(), form.ownerType(), form.viewCode(), form.sortNo(),
                form.required(), form.nextRules(), actions, form.config(), form.extension()));
        if (nativeCondition) { authored.add(nativeGraph(22L, 31L, null).nodes().get(1)); }
        var base = WorkflowValidationFixtures.graph(22L, 31L, null, authored, Map.of());
        var nodes = new ArrayList<WorkflowNodeTemplate>();
        for (var node : base.nodes()) {
            nodes.add(new WorkflowNodeTemplate(node.nodeKey(), node.nodeName(), node.nodeType(), node.ownerType(), node.viewCode(), (nodes.size() + 1) * 10,
                    node.required(), node.nextRules(), node.actionSchema(), node.config(), node.extension()));
        }
        return new WorkflowTemplate(base.id(), base.appId(), base.tenantId(), base.flowCode(), base.flowName(), base.flowMode(), base.version(), base.status(),
                base.serviceScope(), nodes, base.templateConfig(), base.graphDefinition(), base.compiledPayload(), base.contentHash(), base.description(), base.publishedAt(), base.audit());
    }

    private static WorkflowTemplate withUnsafeJson(WorkflowTemplate base, String location, Object unsafe) {
        var node = base.nodes().get(1);
        var value = Map.of("unsafe", unsafe);
        var config = new LinkedHashMap<>(node.config());
        if (location.equals("config")) { config.putAll(value); }
        var nodes = new ArrayList<>(base.nodes());
        nodes.set(1, new WorkflowNodeTemplate(node.nodeKey(), node.nodeName(), node.nodeType(), node.ownerType(), node.viewCode(), node.sortNo(), node.required(),
                location.equals("nextRules") ? value : node.nextRules(), location.equals("actionSchema") ? value : node.actionSchema(), config,
                location.equals("extension") ? value : node.extension()));
        var graph = base.graphDefinition();
        var edges = graph.edges().stream().map(edge -> new WorkflowGraphEdge(edge.edgeKey(), edge.sourceNodeKey(), edge.sourcePort(), edge.targetNodeKey(),
                location.equals("inputMapping") ? value : edge.inputMapping())).toList();
        return new WorkflowTemplate(base.id(), base.appId(), base.tenantId(), base.flowCode(), base.flowName(), base.flowMode(), base.version(), base.status(),
                base.serviceScope(), nodes, location.equals("templateConfig") ? value : base.templateConfig(),
                new WorkflowGraphDefinition(edges, location.equals("limits") ? value : graph.limits(),
                        location.equals("designerPayload") ? value : graph.designerPayload()),
                base.compiledPayload(), base.contentHash(), base.description(), base.publishedAt(), base.audit());
    }

    @Test
    void bothValidationOverloadsThroughRealTransactionProxyOpenNoTransactionAndRecordNoChange() {
        var recorder = mock(io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator.class);
        var transactions = mock(org.springframework.transaction.PlatformTransactionManager.class);
        var adapter = new io.saasforge.workflow.adapter.transaction.SpringTransactionalWorkflowTemplateManagementUseCase(service, recorder);
        var proxy = new org.springframework.aop.framework.ProxyFactory(adapter);
        proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(transactions,
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        var useCase = (io.saasforge.workflow.port.WorkflowTemplateManagementUseCase) proxy.getProxy();
        var snapshot = nativeGraph(22L, 31L, null);
        assertThat(useCase.validateDraft(WorkflowTemplateSnapshotTest.context(), snapshot).errors())
                .extracting(WorkflowTemplateValidationResult.Error::code).containsExactly("WORKFLOW_DATA_SCHEMA_UNAVAILABLE");
        assertThat(useCase.validateDraft(new CreateWorkflowTemplateDraftCommand(WorkflowTemplateSnapshotTest.context(), io.saasforge.metadata.MetadataScope.TENANT, "placeholder", "Draft",
                snapshot.flowMode(), snapshot.nodes(), snapshot.graphDefinition())).errors())
                .extracting(WorkflowTemplateValidationResult.Error::code).containsExactly("WORKFLOW_TEMPLATE_VALIDATION_IDENTITY_REQUIRED");
        verifyNoInteractions(transactions, repository, recorder);
    }

    @Test
    void legacyCreateValidationRejectsNativeIdentityOmissionWithoutRepositoryReadsOrWrites() {
        var snapshot = nativeGraph(22L, 31L, null);
        var result = service.validateDraft(new CreateWorkflowTemplateDraftCommand(WorkflowTemplateSnapshotTest.context(), io.saasforge.metadata.MetadataScope.TENANT, "placeholder", "Draft",
                snapshot.flowMode(), snapshot.nodes(), snapshot.graphDefinition()));
        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).containsExactly(new WorkflowTemplateValidationResult.Error("WORKFLOW_TEMPLATE_VALIDATION_IDENTITY_REQUIRED",
                "Workflow draft identity is required for validation", null, null, "template"));
        verifyNoInteractions(repository);
    }

    @Test
    void fullSnapshotValidationRequiresTrustedExactScopeAndPreservesActualIdentity() throws Exception {
        var snapshot = nativeGraph(22L, 31L, null);
        var result = service.validateDraft(WorkflowTemplateSnapshotTest.context(), snapshot);
        assertThat(result.errors()).extracting(WorkflowTemplateValidationResult.Error::code).containsExactly("WORKFLOW_DATA_SCHEMA_UNAVAILABLE");
        assertThat(snapshot.flowCode()).isEqualTo("actual-flow");
        assertThat(snapshot.version()).isEqualTo(7);
        assertThat(snapshot.compiledPayload()).isEqualTo(Map.of());
        verifyNoInteractions(repository);
    }

    @Test
    void fullSnapshotBridgeKeepsTrustedScopeAndAuthorDigestWithoutAnyRepositoryOperation() {
        var expressions = new WorkflowValidationFixtures.RecordingExpressions();
        var requests = new ArrayList<io.saasforge.workflow.core.graph.WorkflowNodeDataContractRequest>();
        var contracts = new io.saasforge.workflow.core.graph.WorkflowNodeDataContractResolver(List.of(request -> {
            requests.add(request);
            return Optional.of(new io.saasforge.workflow.core.graph.WorkflowNodeDataContract(WorkflowValidationFixtures.SCHEMA, Map.of()));
        }));
        var hasher = new WorkflowTemplateContentHasher();
        var topology = new io.saasforge.workflow.core.graph.WorkflowGraphCompiler();
        var compiler = new io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler(topology,
                new io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec(),
                io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest.compiler(c -> io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest.DESCRIPTOR, expressions),
                new io.saasforge.workflow.core.graph.WorkflowEdgeInputMappingCompiler(contracts), contracts, hasher);
        var fullService = WorkflowReleaseFixtures.configured(repository, new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository(),
                new DefaultWorkflowFormHandlerRegistry(List.of()), new WorkflowFormSchemaValidator(), topology, compiler, hasher, Clock.systemUTC());
        for (Long app : List.of(11L, 22L)) {
            for (Long tenant : List.of(31L, 32L)) {
                var context = new SecurityContext(new io.saasforge.security.TenantContext(tenant, "tenant", "BUSINESS", "Tenant", 1),
                        new io.saasforge.security.AppContext(app, "app", "App", 1), WorkflowTemplateSnapshotTest.context().actor(),
                        java.util.Set.of(), java.util.Set.of(), List.of(), null);
                for (Long targetTenant : new Long[]{null, tenant}) {
                    var snapshot = nativeGraph(app, targetTenant, null);
                    var beforeDigest = hasher.authoringDigest(snapshot);
                    assertThat(fullService.validateDraft(context, snapshot).valid()).isTrue();
                    assertThat(expressions.validation.getLast().identity().resourceId()).isEqualTo("validation:" + beforeDigest);
                    assertThat(requests.getLast().node()).isSameAs(snapshot.nodes().get(1));
                    assertThat(requests.getLast().templateVersion()).isEqualTo(7);
                    assertThat(snapshot.templateConfig()).containsEntry("nested", Map.of("kept", true));
                    assertThat(snapshot.graphDefinition().designerPayload()).containsEntry("designer", List.of(1, 2));
                    assertThat(hasher.authoringDigest(snapshot)).isEqualTo(beforeDigest);
                }
                int before = expressions.validation.size();
                assertThatThrownBy(() -> fullService.validateDraft(context, nativeGraph(app == 11L ? 22L : 11L, tenant, null)))
                        .isInstanceOf(io.saasforge.error.ApplicationException.class).hasMessage("Workflow template scope does not match trusted context");
                assertThatThrownBy(() -> fullService.validateDraft(context, nativeGraph(app, tenant == 31L ? 32L : 31L, null)))
                        .isInstanceOf(io.saasforge.error.ApplicationException.class);
                assertThat(expressions.validation).hasSize(before);
                assertThat(requests).hasSize(before);
            }
        }
        assertThat(expressions.ordinary).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test
    void unsupportedPresentSchemaRequiresIdentityAndAbsentSchemaIsRejected() {
        for (Object schema : List.of(2, 1.0, "1", "SECRET")) {
            var nativeNode = WorkflowValidationFixtures.node("gate", 10, io.saasforge.workflow.core.graph.WorkflowNodeType.CONDITION,
                    Map.of("condition", Map.of("schemaVersion", schema)));
            var template = WorkflowValidationFixtures.graph(22L, 31L, null, List.of(nativeNode), Map.of());
            var result = service.validateDraft(new CreateWorkflowTemplateDraftCommand(WorkflowTemplateSnapshotTest.context(), io.saasforge.metadata.MetadataScope.TENANT, "placeholder", "Draft",
                    template.flowMode(), template.nodes(), template.graphDefinition()));
            assertThat(result.errors()).extracting(WorkflowTemplateValidationResult.Error::code).containsExactly("WORKFLOW_TEMPLATE_VALIDATION_IDENTITY_REQUIRED");
        }
        var legacy = WorkflowValidationFixtures.graph(22L, 31L, null, List.of(WorkflowValidationFixtures.node("gate", 10,
                io.saasforge.workflow.core.graph.WorkflowNodeType.CONDITION, Map.of("condition", Map.of("mode", "ignored")))), Map.of());
        assertThat(service.validateDraft(new CreateWorkflowTemplateDraftCommand(WorkflowTemplateSnapshotTest.context(), io.saasforge.metadata.MetadataScope.TENANT, "placeholder", "Draft",
                legacy.flowMode(), legacy.nodes(), legacy.graphDefinition())).errors())
                .extracting(WorkflowTemplateValidationResult.Error::code).contains("WORKFLOW_CONDITION_CONFIG_INVALID");
        verifyNoInteractions(repository);
    }
}
