package io.saasforge.app.workflow.designer;


import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.app.workflow.web.WorkflowTemplateDraftRequest;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowDesignerAnalysisServiceTest {
    private final WorkflowTemplateManagementUseCase templates = mock(WorkflowTemplateManagementUseCase.class);
    private final WorkflowDesignerAnalysisService service = new WorkflowDesignerAnalysisService(templates,
            new StaticListableBeanFactory().getBeanProvider(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class),
            List.of(), new tools.jackson.databind.json.JsonMapper());

    @Test
    void analyzesCurrentDraftUsingRealIdentityAndOnlyDeclaredStartFields() {
        var context = context(11L);
        var template = template(11L, nodes(), List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
        when(templates.get(context, "flow", 1, io.saasforge.metadata.MetadataScope.TENANT)).thenReturn(template);
        when(templates.validateDraft(any(), any(WorkflowTemplate.class))).thenAnswer(call -> {
            WorkflowTemplate snapshot = call.getArgument(1);
            assertThat(snapshot.id()).isEqualTo(801L);
            return WorkflowTemplateValidationResult.success();
        });

        var result = service.analyze(context, request(template));

        assertThat(result.templateId()).isEqualTo(801L);
        assertThat(result.nativeConditionAvailable()).isFalse();
        var tool = result.nodes().stream().filter(node -> node.nodeKey().equals("tool")).findFirst().orElseThrow();
        assertThat(tool.inputFields()).extracting(WorkflowDesignerAnalysisResponse.Field::path).containsExactly("company.name", "count");
        assertThat(tool.availableInputs()).filteredOn(candidate -> candidate.path().equals("company.name")).singleElement()
                .satisfies(candidate -> { assertThat(candidate.argumentReference()).isFalse(); assertThat(candidate.referenceKey()).isNull(); });
        assertThat(tool.availableInputs()).filteredOn(candidate -> candidate.path().equals("count")).singleElement()
                .satisfies(candidate -> { assertThat(candidate.argumentReference()).isTrue(); assertThat(candidate.referenceKey()).isEqualTo("count"); });
        assertThat(result.edges().getFirst().runtimeAvailable()).isTrue();
    }

    @Test
    void rejectsTemplateFromOtherAppEvenWhenRepositoryReturnsIt() {
        var context = context(22L);
        var foreign = template(11L, nodes(), List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
        when(templates.get(context, "flow", 1, io.saasforge.metadata.MetadataScope.TENANT)).thenReturn(foreign);
        assertThatThrownBy(() -> service.analyze(context, request(foreign))).hasMessageContaining("scope");
    }

    @Test
    void preservesUnavailableProducerInsteadOfInventingFormOutputs() {
        var context = context(11L);
        var form = node("tool", "FORM", Map.of("form", Map.of("formCode", "business-form")));
        var template = template(11L, List.of(nodes().getFirst(), form, nodes().getLast()),
                List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
        when(templates.get(context, "flow", 1, io.saasforge.metadata.MetadataScope.TENANT)).thenReturn(template);
        when(templates.validateDraft(any(), any(WorkflowTemplate.class))).thenReturn(WorkflowTemplateValidationResult.success());
        var result = service.analyze(context, request(template));
        var output = result.nodes().stream().filter(node -> node.nodeKey().equals("tool")).findFirst().orElseThrow().outputPorts().getFirst();
        assertThat(output.available()).isFalse();
        assertThat(output.fields()).isEmpty();
        assertThat(result.nodes().getLast().inputAvailable()).isFalse();
    }

    @Test
    void projectsEachAppsRegisteredToolSchemaAndItsRealWorkflowOutputEnvelope() throws Exception {
        var capabilities = mock(AgentCapabilityRepository.class);
        var beans = new StaticListableBeanFactory();
        beans.addBean("capabilities", capabilities);
        var toolService = new WorkflowDesignerAnalysisService(templates, beans.getBeanProvider(AgentCapabilityRepository.class), List.of(), new tools.jackson.databind.json.JsonMapper());
        for (Long app : List.of(11L, 22L)) {
            var context = context(app);
            var tool = node("tool", "TOOL", Map.of("capabilityCode", "lookup", "capabilityVersion", 1));
            var template = template(app, List.of(nodes().getFirst(), tool, nodes().getLast()),
                    List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
            when(templates.get(context, "flow", 1, io.saasforge.metadata.MetadataScope.TENANT)).thenReturn(template);
            when(templates.validateDraft(any(), any(WorkflowTemplate.class))).thenReturn(WorkflowTemplateValidationResult.success());
            var capability = mock(AgentCapabilityVersion.class);
            when(capability.id()).thenReturn(app * 100);
            when(capability.capabilityId()).thenReturn(app * 10);
            when(capability.scope()).thenReturn(MetadataOwner.tenant(app, 101L));
            when(capability.ref()).thenReturn(AgentCapabilityRef.of("lookup", 1));
            when(capability.status()).thenReturn(AgentCapabilityVersionStatus.ACTIVE);
            when(capability.minimumApprovalMode()).thenReturn(io.saasforge.agent.core.approval.AgentApprovalMode.NONE);
            when(capability.contentHash()).thenReturn("a".repeat(64));
            when(capability.dataClassification()).thenReturn(AgentDataClassification.PUBLIC);
            when(capability.inputSchema()).thenReturn(new tools.jackson.databind.json.JsonMapper().readTree("{\"type\":\"object\",\"properties\":{\"count\":{\"type\":\"integer\",\"title\":\"Count " + app + "\",\"minimum\":1}},\"required\":[\"count\"],\"additionalProperties\":false,\"x-private-route\":\"must-not-leak\"}"));
            when(capability.outputSchema()).thenReturn(new tools.jackson.databind.json.JsonMapper().readTree("{\"type\":\"object\",\"properties\":{\"answer\":{\"type\":\"string\"}},\"required\":[\"answer\"],\"additionalProperties\":false}"));
            when(capabilities.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(app, 101L)), capability.ref())).thenReturn(Optional.of(capability));

            var result = toolService.analyze(context, request(template));
            var projected = result.nodes().get(1);
            assertThat(projected.argumentFields()).singleElement().satisfies(field -> assertThat(field.label()).isEqualTo("Count " + app));
            assertThat(projected.argumentsSchema()).doesNotContainKey("x-private-route");
            assertThat(projected.outputPorts().getFirst().fields()).extracting(WorkflowDesignerAnalysisResponse.Field::path)
                    .contains("output.answer").doesNotContain("answer");
            assertThat(result.nodes().getLast().inputFields()).extracting(WorkflowDesignerAnalysisResponse.Field::path).contains("output.answer");
        }
    }

    @Test
    void retainsIndependentStartSchemaForAnIncompleteGraph() {
        var context = context(11L);
        var template = template(11L, nodes(), List.of());
        when(templates.get(context, "flow", 1, io.saasforge.metadata.MetadataScope.TENANT)).thenReturn(template);
        when(templates.validateDraft(any(), any(WorkflowTemplate.class))).thenReturn(
                WorkflowTemplateValidationResult.invalid("WORKFLOW_TEMPLATE_INVALID", "Graph is incomplete"));
        var result = service.analyze(context, request(template));
        assertThat(result.nodes().getFirst().inputFields()).extracting(WorkflowDesignerAnalysisResponse.Field::path).contains("count");
        assertThat(result.nodes().getFirst().inputAvailable()).isTrue();
        assertThat(result.nodes().get(1).inputAvailable()).isFalse();
        assertThat(result.diagnostics()).isNotEmpty();
    }

    @Test
    void mappedAliasesAdvertiseRuntimeExecutionAndArgumentReferences() {
        var mapping = new WorkflowGraphEdge("a", "start", "ok", "tool", Map.of("alias", Map.of("source", "$.count", "required", true)));
        var template = template(11L, nodes(), List.of(mapping, edge("b", "tool", "end")));
        when(templates.get(any(), org.mockito.ArgumentMatchers.eq("flow"), org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.eq(io.saasforge.metadata.MetadataScope.TENANT))).thenReturn(template);
        when(templates.validateDraft(any(), any(WorkflowTemplate.class))).thenReturn(WorkflowTemplateValidationResult.success());
        var result = service.analyze(context(11L), request(template));
        assertThat(result.diagnostics()).noneMatch(error -> error.code().equals("WORKFLOW_INPUT_MAPPING_RUNTIME_UNAVAILABLE"));
        assertThat(result.edges().getFirst().runtimeAvailable()).isTrue();
        assertThat(result.nodes().get(1).availableInputs()).singleElement().satisfies(candidate -> {
            assertThat(candidate.path()).isEqualTo("alias");
            assertThat(candidate.available()).isTrue();
            assertThat(candidate.argumentReference()).isTrue();
            assertThat(candidate.referenceKey()).isEqualTo("alias");
        });
    }

    @Test
    void appSharedTemplatesAnalyzeAppCapabilityWithoutSelectingTenantOverride() throws Exception {
        var repository = mock(AgentCapabilityRepository.class);
        var beans = new StaticListableBeanFactory();
        beans.addBean("capabilities", repository);
        var scoped = new WorkflowDesignerAnalysisService(templates, beans.getBeanProvider(AgentCapabilityRepository.class), List.of(), new tools.jackson.databind.json.JsonMapper());
        for (Long app : List.of(11L, 22L)) {
            var tool = node("tool", "TOOL", Map.of("capabilityCode", "lookup", "capabilityVersion", 1));
            var graph = template(app, List.of(nodes().getFirst(), tool, nodes().getLast()), List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
            var shared = new WorkflowTemplate(graph.id(), app, null, graph.flowCode(), graph.flowName(), graph.flowMode(), graph.version(),
                    graph.status(), graph.serviceScope(), graph.nodes(), graph.templateConfig(), graph.graphDefinition(), Map.of(), null, null, null, graph.audit());
            var appCapability = scopedCapability(app, null, "App " + app);
            var tenantCapability = scopedCapability(app, 101L, "Tenant " + app);
            when(repository.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(app)), appCapability.ref())).thenReturn(Optional.of(appCapability));
            when(repository.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(app, 101L)), tenantCapability.ref())).thenReturn(Optional.of(tenantCapability));
            when(templates.get(context(app), "flow", 1, io.saasforge.metadata.MetadataScope.APP)).thenReturn(shared);
            when(templates.validateDraft(any(), any(WorkflowTemplate.class))).thenReturn(WorkflowTemplateValidationResult.success());
            var inspected = scoped.inspect(context(app), request(shared));
            assertThat(inspected.snapshot().tenantId()).isNull();
            assertThat(inspected.tools().version("tool")).isSameAs(appCapability);
            var projected = inspected.response().nodes().get(1);
            assertThat(projected.argumentFields()).singleElement().satisfies(field -> assertThat(field.label()).isEqualTo("App " + app));
            org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(app, 101L)), appCapability.ref());
        }
    }

    @Test
    void activeToolThatRequiresIndependentApprovalIsRejectedBeforeExecution() throws Exception {
        var repository = mock(AgentCapabilityRepository.class);
        var beans = new StaticListableBeanFactory();
        beans.addBean("capabilities", repository);
        var scoped = new WorkflowDesignerAnalysisService(templates, beans.getBeanProvider(AgentCapabilityRepository.class), List.of(), new tools.jackson.databind.json.JsonMapper());
        var tool = node("tool", "TOOL", Map.of("capabilityCode", "lookup", "capabilityVersion", 1));
        var graph = template(11L, List.of(nodes().getFirst(), tool, nodes().getLast()), List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
        var capability = scopedCapability(11L, 101L, "Approve required");
        when(capability.minimumApprovalMode()).thenReturn(io.saasforge.agent.core.approval.AgentApprovalMode.SINGLE);
        when(repository.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(11L, 101L)), capability.ref())).thenReturn(Optional.of(capability));
        when(templates.get(context(11L), "flow", 1, io.saasforge.metadata.MetadataScope.TENANT)).thenReturn(graph);
        when(templates.validateDraft(any(), any(WorkflowTemplate.class))).thenReturn(WorkflowTemplateValidationResult.success());
        assertThat(scoped.analyze(context(11L), request(graph)).diagnostics()).anySatisfy(error -> {
            assertThat(error.nodeKey()).isEqualTo("tool");
            assertThat(error.code()).isEqualTo("WORKFLOW_TOOL_APPROVAL_UNAVAILABLE");
        });
    }

    @Test
    void registeredLoopReducersAreAvailableToTheSameDraftDataAnalysis() {
        var registry = io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry.from(Map.of("collect", TestWorkflowLoopReducers.declared("collect", reduced -> Map.of())));
        var beans = new StaticListableBeanFactory();
        beans.addBean("reducers", registry);
        var analysis = new WorkflowDesignerAnalysisService(templates, beans.getBeanProvider(AgentCapabilityRepository.class), List.of(),
                new tools.jackson.databind.json.JsonMapper(), null, null, beans.getBeanProvider(io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry.class));
        var loop = node("loop", "LOOP", Map.of("maxIterations", 2, "outputStrategy", "REDUCE", "reducerKey", "collect"));
        var graph = template(11L, List.of(nodes().getFirst(), loop, nodes().get(1), nodes().getLast()), List.of(
                edge("a", "start", "loop"), new WorkflowGraphEdge("body", "loop", "body", "tool", Map.of()),
                edge("back", "tool", "loop"), new WorkflowGraphEdge("done", "loop", "done", "end", Map.of())));
        when(templates.get(context(11L), "flow", 1, io.saasforge.metadata.MetadataScope.TENANT)).thenReturn(graph);
        when(templates.validateDraft(any(), any(WorkflowTemplate.class))).thenReturn(WorkflowTemplateValidationResult.success());
        var inspected = analysis.inspect(context(11L), request(graph));
        assertThat(inspected.index()).isNotNull();
        assertThat(inspected.response().edges().getFirst().sourceFields()).extracting(WorkflowDesignerAnalysisResponse.Field::path).contains("count");
    }

    private AgentCapabilityVersion scopedCapability(Long app, Long tenant, String title) throws Exception {
        var capability = mock(AgentCapabilityVersion.class);
        when(capability.id()).thenReturn(app * 100 + (tenant == null ? 0 : 1));
        when(capability.capabilityId()).thenReturn(app * 10);
        when(capability.scope()).thenReturn(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app, tenant));
        when(capability.ref()).thenReturn(AgentCapabilityRef.of("lookup", 1));
        when(capability.status()).thenReturn(AgentCapabilityVersionStatus.ACTIVE);
            when(capability.minimumApprovalMode()).thenReturn(io.saasforge.agent.core.approval.AgentApprovalMode.NONE);
        when(capability.contentHash()).thenReturn("a".repeat(64));
        when(capability.dataClassification()).thenReturn(AgentDataClassification.PUBLIC);
        when(capability.inputSchema()).thenReturn(new tools.jackson.databind.json.JsonMapper().readTree("{\"type\":\"object\",\"properties\":{\"count\":{\"type\":\"integer\",\"title\":\"" + title + "\"}}}"));
        when(capability.outputSchema()).thenReturn(new tools.jackson.databind.json.JsonMapper().readTree("{\"type\":\"object\",\"properties\":{\"answer\":{\"type\":\"string\"}},\"additionalProperties\":false}"));
        return capability;
    }

    static WorkflowDesignerAnalysisRequest request(WorkflowTemplate template) {
        return new WorkflowDesignerAnalysisRequest("flow", 1, new WorkflowTemplateDraftRequest(template.tenantId() == null ? io.saasforge.metadata.MetadataScope.APP : io.saasforge.metadata.MetadataScope.TENANT, "Draft", WorkflowFlowMode.GRAPH, template.nodes().stream().map(node -> new WorkflowTemplateDraftRequest.WorkflowTemplateNodeRequest(node.nodeKey(), node.nodeName(), node.nodeType(), node.ownerType(), node.viewCode(), node.sortNo(), node.required(), node.nextRules(), node.actionSchema(), node.config(), node.extension())).toList(), template.graphDefinition(), null, null));
    }

    static WorkflowTemplate template(Long app, List<WorkflowNodeTemplate> nodes, List<WorkflowGraphEdge> edges) {
        return new WorkflowTemplate(801L, app, 101L, "flow", "Flow", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT,
                null, nodes, Map.of(), new WorkflowGraphDefinition(edges, Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowDesignerAnalysisServiceTest"), java.time.Instant.EPOCH));
    }

    static List<WorkflowNodeTemplate> nodes() {
        return List.of(node("start", "START", Map.of("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields", List.of(
                Map.of("path", "count", "type", "NUMBER", "required", true, "nullable", false),
                Map.of("path", "company.name", "type", "STRING", "required", true, "nullable", false))))),
                node("tool", "TOOL", Map.of()), node("end", "END", Map.of()));
    }

    static WorkflowGraphEdge edge(String key, String source, String target) {
        return new WorkflowGraphEdge(key, source, "ok", target, Map.of());
    }

    static WorkflowNodeTemplate node(String key, String type, Map<String, Object> config) {
        return new WorkflowNodeTemplate(key, key, io.saasforge.workflow.core.graph.WorkflowNodeType.valueOf(type), WorkflowOwnerType.PLATFORM, key, 1, true, Map.of(), Map.of(), config, Map.of("nodeType", type));
    }

    static SecurityContext context(Long appId) {
        return new SecurityContext(new TenantContext(101L, "tenant", "BUSINESS", "Tenant", 1L),
                new AppContext(appId, "app-" + appId, "App", 1L), Set.of(101L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 901L, "Designer", "INTERNAL"), Set.of("ADMIN"),
                Set.of("workflow:template:edit"), List.of(new io.saasforge.security.SecurityDataScope("workflow:template",
                        io.saasforge.security.DataScopeType.ALL, null)), null, Set.of(), Set.of(), "trace", AuthenticationMethod.BEARER);
    }
}
