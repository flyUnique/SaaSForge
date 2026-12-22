package io.saasforge.app.workflow.designer;

import io.saasforge.app.workflow.http.WorkflowHttpProfileAccess;
import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.expression.model.ExpressionAuthoringProfile;
import io.saasforge.expression.model.ExpressionExecutionMode;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.sandbox.application.SandboxRouteResolver;
import io.saasforge.sandbox.application.execution.ConfiguredSandboxSystemActorPolicy;
import io.saasforge.sandbox.application.execution.SandboxSystemActorPolicy;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import io.saasforge.workflow.core.runtime.WorkflowNativeConditionEvaluator;
import io.saasforge.workflow.core.runtime.WorkflowWaitNodeExecutorResolver;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.context;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.edge;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.node;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.nodes;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisServiceTest.template;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.same;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.verifyNoInteractions;

class WorkflowDesignerRuntimeCapabilitiesTest {
    private final StaticListableBeanFactory beans = new StaticListableBeanFactory();
    private final AgentCapabilityRepository repository = mock(AgentCapabilityRepository.class);
    private final CapabilityExecutor executor = mock(CapabilityExecutor.class);
    private final MetadataOwnerAuthorizationPort authority = mock(MetadataOwnerAuthorizationPort.class);

    @Test
    void installationQueriesTheAuthorizedOwnerForBothAppsAndPreservesTheOriginalSession() {
        beans.addBean("engine", mock(GraphWorkflowEngine.class));
        beans.addBean("capabilities", repository);
        when(executor.supports(any())).thenReturn(true);
        var service = service(List.of(node -> Optional.of(ignored -> null)));
        for (Long app : List.of(11L, 22L)) {
            var original = context(app).withSessionId(700L + app);
            for (Long tenant : new Long[] {201L, null}) {
                var owner = new NativeMetadataOwner(tenant == null ? MetadataScope.APP : MetadataScope.TENANT, app, tenant);
                var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app, tenant);
                var capability = mock(AgentCapabilityVersion.class);
                when(capability.scope()).thenReturn(scope);
                when(capability.ref()).thenReturn(AgentCapabilityRef.of("lookup", 1));
                when(capability.status()).thenReturn(AgentCapabilityVersionStatus.ACTIVE);
                when(capability.minimumApprovalMode()).thenReturn(AgentApprovalMode.NONE);
                when(repository.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), capability.ref())).thenReturn(Optional.of(capability));
                when(authority.requireAllowed(same(original), eq(owner), eq("workflow:template:publish")))
                        .thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, tenant == null ? null : "target-tenant", false));
                var target = ownedTemplate(app, tenant, List.of(nodes().getFirst(),
                        node("tool", "TOOL", Map.of("capabilityCode", "lookup", "capabilityVersion", 1)), nodes().getLast()));
                assertThat(service.validateInstallation(original, owner, target)).isEmpty();
                verify(repository).findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), capability.ref());
                verify(authority).requireAllowed(same(original), eq(owner), eq("workflow:template:publish"));
                assertThat(original.tenantId()).isEqualTo(101L);
                assertThat(original.sessionId()).isEqualTo(700L + app);
            }
            // APP installation resolves its shared capability directly, never the operation tenant's override.
            verify(repository, never()).findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(app, 101L)), AgentCapabilityRef.of("lookup", 1));
        }
    }

    @Test
    void installationOwnerMismatchAndPublishPermissionDenialStopBeforeCapabilityQueries() {
        var original = context(11L).withSessionId(711L);
        var target = ownedTemplate(11L, 201L, List.of(nodes().getFirst(), nodes().getLast()));
        var service = service(List.of());
        assertThatThrownBy(() -> service.validateInstallation(original, new NativeMetadataOwner(MetadataScope.TENANT, 22L, 201L), target))
                .hasMessageContaining("owner");
        assertThatThrownBy(() -> service.validateInstallation(original, new NativeMetadataOwner(MetadataScope.TENANT, 11L, 202L), target))
                .hasMessageContaining("owner");
        verifyNoInteractions(authority, repository);
        var realAuthority = new io.saasforge.iam.application.MetadataOwnerAuthorizationService(
                mock(io.saasforge.iam.application.IamAuthenticationService.class),
                mock(io.saasforge.iam.port.IamAppRepository.class), mock(io.saasforge.iam.port.IamAccessRepository.class));
        assertThatThrownBy(() -> service(List.of(), realAuthority).validateInstallation(original,
                new NativeMetadataOwner(MetadataScope.TENANT, 11L, 201L), target)).hasMessageContaining("METADATA_OWNER_ACCESS_DENIED");
        verifyNoInteractions(repository);
        assertThatThrownBy(() -> service.validate(original, target)).hasMessageContaining("trusted context");
    }

    @Test
    void installationSandboxPreflightUsesTheTargetOwnerTenantWithoutCreatingAReplacementCaller() {
        beans.addBean("engine", mock(GraphWorkflowEngine.class));
        var routes = mock(SandboxRouteResolver.class);
        beans.addBean("routes", routes);
        var requests = new java.util.ArrayList<SandboxSystemActorPolicy.PreflightRequest>();
        beans.addBean("policy", new SandboxSystemActorPolicy() {
            @Override public SandboxSystemActorBinding requireBinding(io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand command) {
                throw new AssertionError("Installation validation must not create runtime authority");
            }
            @Override public void validateBinding(PreflightRequest request) { requests.add(request); }
        });
        var service = service(List.of(node -> Optional.of(ignored -> null)));
        for (Long app : List.of(11L, 22L)) {
            var original = context(app).withSessionId(700L + app);
            var owner = new NativeMetadataOwner(MetadataScope.TENANT, app, 201L);
            when(authority.requireAllowed(same(original), eq(owner), eq("workflow:template:publish")))
                    .thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, "target-tenant", false));
            assertThat(service.validateInstallation(original, owner, ownedTemplate(app, 201L, List.of(nodes().getFirst(),
                    node("sandbox", "SANDBOX", Map.of("sandbox", sandboxConfig())), nodes().getLast())))).isEmpty();
        }
        assertThat(requests).extracting(request -> request.scope().sourceAppId()).containsExactly(11L, 22L);
        assertThat(requests).allSatisfy(request -> assertThat(request.scope().tenantId()).isEqualTo(201L));
    }

    private static io.saasforge.workflow.core.WorkflowTemplate ownedTemplate(Long app, Long tenant,
            List<io.saasforge.workflow.core.WorkflowNodeTemplate> nodes) {
        var base = template(app, nodes, nodes.size() == 2 ? List.of(edge("a", "start", "end"))
                : List.of(edge("a", "start", nodes.get(1).nodeKey()), edge("b", nodes.get(1).nodeKey(), "end")));
        return new io.saasforge.workflow.core.WorkflowTemplate(base.id(), app, tenant, base.flowCode(), base.flowName(),
                base.flowMode(), base.version(), io.saasforge.workflow.core.WorkflowTemplateStatus.SEALED, base.serviceScope(),
                base.nodes(), base.templateConfig(), base.graphDefinition(), Map.of(), null, base.description(), null, base.audit());
    }

    @Test
    void nativeAndWaitAvailabilityRequiresInstalledProvidersAndKeepsChildWorkflowsDisabled() {
        beans.addBean("engine", mock(GraphWorkflowEngine.class));
        var resolver = new WorkflowWaitNodeExecutorResolver(Clock.systemUTC());
        var service = service(List.of(resolver));
        assertThat(service.nativeConditionAvailable()).isFalse();
        beans.addBean("native", mock(WorkflowNativeConditionEvaluator.class));
        beans.addBean("compiler", mock(ExpressionCompiler.class));
        beans.addBean("evaluator", mock(ExpressionEvaluator.class));
        assertThat(service.nativeConditionAvailable()).isFalse();
        ExpressionProviderCoordinates coordinates = new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1");
        beans.addBean("descriptors", (ExpressionProviderDescriptorResolver) requested -> new ExpressionProviderDescriptor(
                coordinates, "safe", "engine", Optional.of(new ExpressionAuthoringProfile(new ExpressionPolicy(
                "safe", ExpressionTrustLevel.UNTRUSTED_AUTHOR, Set.of("input"), Set.of(), ExpressionHardLimits.defaults()),
                Set.of("EQUALS"), ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS)), testCapabilities()));
        service = service(List.of(resolver));
        assertThat(service.nativeConditionAvailable()).isTrue();
        assertThat(service.nodeCapabilities()).filteredOn(value -> value.nodeType() == WorkflowNodeType.WAIT)
                .hasSize(3).allSatisfy(value -> assertThat(value.available()).isTrue());
        assertThat(service.nodeCapabilities()).filteredOn(value -> value.nodeType() == WorkflowNodeType.SUB_WORKFLOW)
                .singleElement().satisfies(value -> assertThat(value.available()).isFalse());
        assertThat(service(List.of()).nodeCapabilities()).filteredOn(value -> value.nodeType() == WorkflowNodeType.WAIT)
                .allSatisfy(value -> assertThat(value.available()).isFalse());
    }

    @Test
    void catalogAndPublishDiagnosticsBlockApprovalRequiredToolsForEachAppWithoutWeakeningPolicy() {
        beans.addBean("engine", mock(GraphWorkflowEngine.class));
        beans.addBean("capabilities", repository);
        when(executor.supports(any())).thenReturn(true);
        WorkflowNodeExecutorResolver tools = node -> node.nodeType() == WorkflowNodeType.TOOL
                ? Optional.of(ignored -> null) : Optional.empty();
        var service = service(List.of(tools));
        for (Long app : List.of(11L, 22L)) {
            var scope = MetadataOwner.tenant(app, 101L);
            var capability = mock(AgentCapabilityVersion.class);
            when(capability.id()).thenReturn(app * 100);
            when(capability.scope()).thenReturn(scope);
            when(capability.ref()).thenReturn(AgentCapabilityRef.of("lookup", 1));
            when(capability.status()).thenReturn(AgentCapabilityVersionStatus.ACTIVE);
            when(capability.minimumApprovalMode()).thenReturn(AgentApprovalMode.DUAL);
            when(repository.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), capability.ref())).thenReturn(Optional.of(capability));
            when(repository.listVisiblePublishedVersions(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), 0, 200)).thenReturn(List.of(capability));
            var graph = template(app, List.of(nodes().getFirst(), node("tool", "TOOL", Map.of("capabilityCode", "lookup", "capabilityVersion", 1)), nodes().getLast()),
                    List.of(edge("a", "start", "tool"), edge("b", "tool", "end")));
            assertThat(service.toolCapabilities(context(app), io.saasforge.metadata.MetadataScope.TENANT)).singleElement().satisfies(value -> {
                assertThat(value.available()).isFalse();
                assertThat(value.unavailableReason()).isEqualTo(WorkflowDesignerRuntimeCapabilities.TOOL_APPROVAL_UNAVAILABLE);
            });
            assertThat(service.validate(context(app), graph)).anySatisfy(error -> {
                assertThat(error.nodeKey()).isEqualTo("tool");
                assertThat(error.code()).isEqualTo(WorkflowDesignerRuntimeCapabilities.TOOL_APPROVAL_UNAVAILABLE);
            });
            assertThat(capability.minimumApprovalMode()).isEqualTo(AgentApprovalMode.DUAL);
            when(capability.minimumApprovalMode()).thenReturn(AgentApprovalMode.NONE);
            assertThat(service.toolCapabilities(context(app), io.saasforge.metadata.MetadataScope.TENANT)).singleElement().satisfies(value -> assertThat(value.available()).isTrue());
        }
    }

    @Test
    void sandboxPublishPreflightsEnabledWorkflowBindingAndItsSelectorsAndWaitForBothApps() {
        beans.addBean("engine", mock(GraphWorkflowEngine.class));
        beans.addBean("routes", mock(SandboxRouteResolver.class));
        SandboxRuntimeProperties properties = new SandboxRuntimeProperties();
        assertThat(service(List.of(node -> Optional.of(ignored -> null))).unavailableReason(context(11L),io.saasforge.metadata.MetadataScope.TENANT,
                node("sandbox", "SANDBOX", Map.of("sandbox", sandboxConfig())))).isEqualTo("WORKFLOW_SANDBOX_POLICY_UNAVAILABLE");
        beans.addBean("policy", new ConfiguredSandboxSystemActorPolicy(properties));
        var service = service(List.of(node -> Optional.of(ignored -> null)));
        for (Long app : List.of(11L, 22L)) {
            var sandbox = node("sandbox", "SANDBOX", Map.of("sandbox", sandboxConfig()));
            var graph = template(app, List.of(nodes().getFirst(), sandbox, nodes().getLast()),
                    List.of(edge("a", "start", "sandbox"), edge("b", "sandbox", "end")));
            assertThat(service.unavailableReason(context(app), io.saasforge.metadata.MetadataScope.TENANT, sandbox)).isEqualTo("WORKFLOW_SANDBOX_POLICY_UNAVAILABLE");
            SandboxRuntimeProperties.Execution.SystemActor actor = new SandboxRuntimeProperties.Execution.SystemActor();
            actor.setTemplateCode("python"); actor.setTemplateVersion(1);
            actor.setProfileCode("small"); actor.setProfileVersion(1);
            actor.setProviderRouteCode("route"); actor.setProviderRouteVersion(1);
            actor.setMaximumWait(java.time.Duration.ofSeconds(30));
            actor.setMaximumInlineOutputBytes(4096);
            properties.getExecution().setSystemActors(Map.of("WORKFLOW", actor));
            assertThat(service.unavailableReason(context(app), io.saasforge.metadata.MetadataScope.TENANT, sandbox)).isNull();
            actor.setEnabled(false);
            assertThat(service.validate(context(app), graph)).anySatisfy(error ->
                    assertThat(error.code()).isEqualTo("WORKFLOW_SANDBOX_POLICY_UNAVAILABLE"));
            actor.setEnabled(true);
            actor.setTemplateVersion(2);
            assertThat(service.unavailableReason(context(app), io.saasforge.metadata.MetadataScope.TENANT, sandbox)).isEqualTo("WORKFLOW_SANDBOX_POLICY_UNAVAILABLE");
            actor.setTemplateVersion(1); actor.setProfileCode("other");
            assertThat(service.unavailableReason(context(app), io.saasforge.metadata.MetadataScope.TENANT, sandbox)).isEqualTo("WORKFLOW_SANDBOX_POLICY_UNAVAILABLE");
            actor.setProfileCode("small"); actor.setProviderRouteVersion(2);
            assertThat(service.unavailableReason(context(app), io.saasforge.metadata.MetadataScope.TENANT, sandbox)).isEqualTo("WORKFLOW_SANDBOX_POLICY_UNAVAILABLE");
            actor.setProviderRouteVersion(1); actor.setMaximumWait(java.time.Duration.ofSeconds(5));
            assertThat(service.unavailableReason(context(app), io.saasforge.metadata.MetadataScope.TENANT, sandbox)).isEqualTo("WORKFLOW_SANDBOX_POLICY_UNAVAILABLE");
            properties.getExecution().setSystemActors(Map.of());
        }
    }

    @Test
    void sandboxPreflightPassesTrustedScopesWithoutConstructingExecutionIdentity() {
        beans.addBean("engine", mock(GraphWorkflowEngine.class));
        beans.addBean("routes", mock(SandboxRouteResolver.class));
        List<SandboxSystemActorPolicy.PreflightRequest> requests = new java.util.ArrayList<>();
        beans.addBean("policy", new SandboxSystemActorPolicy() {
            @Override
            public SandboxSystemActorBinding requireBinding(io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand command) {
                throw new AssertionError("Authoring must not create runtime authority");
            }
            @Override
            public void validateBinding(PreflightRequest request) { requests.add(request); }
        });
        var service = service(List.of(node -> Optional.of(ignored -> null)));
        for (Long app : List.of(11L, 22L)) {
            assertThat(service.unavailableReason(context(app), io.saasforge.metadata.MetadataScope.TENANT, node("sandbox", "SANDBOX", Map.of("sandbox", sandboxConfig())))).isNull();
        }
        assertThat(requests).extracting(request -> request.scope().sourceAppId()).containsExactly(11L, 22L);
        assertThat(requests).allSatisfy(request -> {
            assertThat(request.scope().tenantId()).isEqualTo(101L);
            assertThat(request.actorType()).isEqualTo("WORKFLOW");
            assertThat(request.resourceScopes().template()).isEqualTo(io.saasforge.metadata.MetadataScope.APP);
            assertThat(request.resourceScopes().providerRoute()).isEqualTo(io.saasforge.metadata.MetadataScope.GLOBAL);
        });
    }

    @Test
    void applicationContextInjectsReadOnlyPolicyPreflightIntoAvailability() {
        SandboxSystemActorPolicy policy = new SandboxSystemActorPolicy() {
            @Override
            public SandboxSystemActorBinding requireBinding(io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand command) {
                throw new AssertionError("Execution binding must not run during availability");
            }
            @Override
            public void validateBinding(PreflightRequest request) {
                if (!request.scope().sourceAppId().equals(11L)) { throw new IllegalArgumentException("Policy does not permit this App"); }
            }
        };
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withBean(WorkflowDesignerRuntimeCapabilities.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(GraphWorkflowEngine.class, () -> mock(GraphWorkflowEngine.class))
                .withBean(SandboxRouteResolver.class, () -> mock(SandboxRouteResolver.class))
                .withBean(SandboxSystemActorPolicy.class, () -> policy)
                .withBean(MetadataOwnerAuthorizationPort.class, () -> authority)
                .withBean(WorkflowNodeExecutorResolver.class, () -> node -> Optional.of(ignored -> null))
                .run(context -> {
                    var service = context.getBean(WorkflowDesignerRuntimeCapabilities.class);
                    var sandbox = node("sandbox", "SANDBOX", Map.of("sandbox", sandboxConfig()));
                    assertThat(service.unavailableReason(context(11L), io.saasforge.metadata.MetadataScope.TENANT, sandbox)).isNull();
                    assertThat(service.unavailableReason(context(22L), io.saasforge.metadata.MetadataScope.TENANT, sandbox)).isEqualTo("WORKFLOW_SANDBOX_POLICY_UNAVAILABLE");
                });
    }

    private static Map<String, Object> sandboxConfig() {
        return Map.of("template", Map.of("scope", "APP", "code", "python", "version", 1),
                "profile", Map.of("scope", "APP", "code", "small", "version", 1),
                "providerRoute", Map.of("scope", "GLOBAL", "code", "route", "version", 1),
                "process", Map.of("executable", "python", "args", List.of("run.py"), "limits",
                        Map.of("cpuCount", 1, "memoryBytes", 4096, "outputBytes", 1024, "wallClockTimeoutMillis", 1000)),
                "waitTimeoutMillis", 10000);
    }

    @Test
    void ambiguousToolExecutorsAreUnavailableLikeTheDispatcher() {
        var capability = mock(AgentCapabilityVersion.class);
        when(capability.status()).thenReturn(AgentCapabilityVersionStatus.ACTIVE);
        when(capability.minimumApprovalMode()).thenReturn(AgentApprovalMode.NONE);
        when(executor.supports(capability)).thenReturn(true);
        var service = new WorkflowDesignerRuntimeCapabilities(beans.getBeanProvider(GraphWorkflowEngine.class),
                beans.getBeanProvider(WorkflowNativeConditionEvaluator.class), beans.getBeanProvider(ExpressionCompiler.class),
                beans.getBeanProvider(ExpressionEvaluator.class), beans.getBeanProvider(ExpressionProviderDescriptorResolver.class),
                List.of(), beans.getBeanProvider(AgentCapabilityRepository.class), List.of(executor, executor),
                beans.getBeanProvider(SandboxRouteResolver.class), beans.getBeanProvider(SandboxSystemActorPolicy.class), authority, new tools.jackson.databind.json.JsonMapper(), beans.getBeanProvider(WorkflowHttpProfileAccess.class));
        assertThat(service.toolUnavailableReason(capability)).isEqualTo("WORKFLOW_TOOL_EXECUTOR_AMBIGUOUS");
    }

    private WorkflowDesignerRuntimeCapabilities service(List<WorkflowNodeExecutorResolver> resolvers) {
        return service(resolvers, authority);
    }

    private WorkflowDesignerRuntimeCapabilities service(List<WorkflowNodeExecutorResolver> resolvers, MetadataOwnerAuthorizationPort owners) {
        return new WorkflowDesignerRuntimeCapabilities(beans.getBeanProvider(GraphWorkflowEngine.class),
                beans.getBeanProvider(WorkflowNativeConditionEvaluator.class), beans.getBeanProvider(ExpressionCompiler.class),
                beans.getBeanProvider(ExpressionEvaluator.class), beans.getBeanProvider(ExpressionProviderDescriptorResolver.class),
                resolvers, beans.getBeanProvider(AgentCapabilityRepository.class), List.of(executor),
                beans.getBeanProvider(SandboxRouteResolver.class), beans.getBeanProvider(SandboxSystemActorPolicy.class), owners, new tools.jackson.databind.json.JsonMapper(), beans.getBeanProvider(WorkflowHttpProfileAccess.class));
    }

    private static io.saasforge.expression.model.ExpressionCapabilities testCapabilities() {
        return new io.saasforge.expression.model.ExpressionCapabilities(
                java.util.Set.of(io.saasforge.expression.model.ExpectedResultType.BOOLEAN), true, java.util.Set.of(),
                new io.saasforge.expression.model.ExpressionImplementationManifest(
                        java.util.Map.of("test-provider", "sha256:" + "a".repeat(64)), java.util.Map.of(), java.util.Map.of()));
    }
}
