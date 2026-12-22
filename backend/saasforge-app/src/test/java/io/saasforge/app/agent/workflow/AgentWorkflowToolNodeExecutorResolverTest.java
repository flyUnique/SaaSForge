package io.saasforge.app.agent.workflow;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.CapabilityApprovalRequired;
import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.agent.port.runtime.CapabilityResults;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthority;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionContext;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentWorkflowToolNodeExecutorResolverTest {

    private static final Instant NOW = Instant.parse("2026-08-28T02:15:30Z");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final String HASH = "a".repeat(64);

    private final CapturingToolDispatcher dispatcher = new CapturingToolDispatcher();
    private final CapturingCurrentSecurityContextResolver securityContexts =
            new CapturingCurrentSecurityContextResolver(trustedSecurityContext());
    private final AgentWorkflowToolNodeExecutorResolver resolver = new AgentWorkflowToolNodeExecutorResolver(
            dispatcher,
            new FixedWorkflowInstanceRepository(new WorkflowInstance(101L, 202L, 303L, "generic_tool_flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 7, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64))),
            new FixedWorkflowRunExecutionAuthorityRepository(authority()),
            securityContexts,
            OBJECT_MAPPER,
            Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void supportsOnlyToolNodes() {
        assertThat(resolver.resolve(toolNode())).isPresent();
        assertThat(resolver.resolve(node("agent", WorkflowNodeType.AGENT, Map.of()))).isEmpty();
        assertThat(resolver.resolve(node("sandbox", WorkflowNodeType.SANDBOX, Map.of()))).isEmpty();
    }

    @Test
    void dispatchesCapabilityWithPersistedWorkflowScopeAndMappedArguments() {
        dispatcher.nextResult = CapabilityResults.executed(
                404L,
                OBJECT_MAPPER.createObjectNode()
                        .put("matched", true)
                        .put("normalizedName", "ACME LIMITED"),
                AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE)
        );

        WorkflowNodeExecutionResult result = resolver.resolve(toolNode()).orElseThrow()
                .execute(new WorkflowNodeExecutionContext(101L, 303L, 404L, "lookup_company", WorkflowNodeType.TOOL, Map.of(
                                "companyName", "Acme Limited",
                                "requestId", "REQ-1001"
                        ), toolNode().config(), Map.of(), 2, java.time.Instant.parse("2026-09-01T00:00:00Z")));

        CapabilityDispatchCommand command = dispatcher.commands.getFirst();
        assertThat(command.context().tenantId()).isEqualTo(101L);
        assertThat(command.context().appId()).isEqualTo(202L);
        assertThat(command.context().appCode()).isEqualTo("trusted-app");
        assertThat(command.context().actor().actorType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(command.context().actor().actorId()).isEqualTo(71L);
        assertThat(command.context().permissionCodes()).containsExactly("agent:tool:trusted:execute");
        assertThat(command.context().roleCodes()).containsExactly("trusted-workflow-runner");
        assertThat(command.context().authMethod()).isEqualTo(AuthenticationMethod.BEARER);
        assertThat(command.context().sessionId()).isEqualTo(81L);
        assertThat(command.context().traceId()).isEqualTo("trusted-trace");
        assertThat(securityContexts.snapshots).containsExactly(authority().identitySnapshot());
        assertThat(command.runId()).isEqualTo(303L);
        assertThat(command.asyncJobId()).isEqualTo(404L);
        assertThat(command.stepId()).isEqualTo(404L);
        assertThat(command.toolCallId()).isEqualTo(404L);
        assertThat(command.agentReleaseId()).isEqualTo(303L);
        assertThat(command.capabilityCode()).isEqualTo("tenant.company.lookup");
        assertThat(command.capabilityVersion()).isEqualTo(3);
        assertThat(command.approvalExpiresAt()).isEqualTo(NOW.plusSeconds(900));
        assertThat(command.idempotencyKey())
                .isEqualTo("workflow-tool:tenant:101:app:202:instance:303:node-run:404:attempt:2:tenant.company.lookup:3");
        assertThat(command.proposedArguments().path("source").asText()).isEqualTo("workflow");
        assertThat(command.proposedArguments().path("name").asText()).isEqualTo("Acme Limited");
        assertThat(command.proposedArguments().path("requestId").asText()).isEqualTo("REQ-1001");

        assertThat(result).isInstanceOf(WorkflowNodeExecutionResult.Succeeded.class);
        WorkflowNodeExecutionResult.Succeeded succeeded = (WorkflowNodeExecutionResult.Succeeded) result;
        assertThat(succeeded.selectedPorts()).containsExactly("ok");
        assertThat(succeeded.usage()).containsEntry("TOOL_CALL", BigDecimal.ONE);
        assertThat(succeeded.outputRefs())
                .containsEntry("schemaVersion", AgentWorkflowToolNodeExecutorResolver.RESULT_SCHEMA_VERSION)
                .containsEntry("toolCallId", "404")
                .containsKey("output")
                .containsKey("outputDigest")
                .containsEntry("budgetOverrun", false);
        @SuppressWarnings("unchecked")
        Map<String, Object> output = (Map<String, Object>) succeeded.outputRefs().get("output");
        assertThat(output)
                .containsEntry("matched", true)
                .containsEntry("normalizedName", "ACME LIMITED");
    }

    @Test
    void mapsRejectedCapabilityToTerminalWorkflowFailure() {
        dispatcher.nextResult = new CapabilityRejected(404L, "AGENT_CAPABILITY_PERMISSION_DENIED", "permission denied");

        WorkflowNodeExecutionResult result = resolver.resolve(toolNode()).orElseThrow()
                .execute(context(toolNode()));

        assertThat(result).isInstanceOfSatisfying(
                WorkflowNodeExecutionResult.TerminalFailure.class,
                failure -> {
                    assertThat(failure.errorCode()).isEqualTo("AGENT_CAPABILITY_PERMISSION_DENIED");
                    assertThat(failure.safeSummary()).isEqualTo("permission denied");
                }
        );
    }

    @Test
    void doesNotPretendAgentApprovalBoundaryCompletesWorkflowToolExecution() {
        dispatcher.nextResult = new CapabilityApprovalRequired(404L, 505L, NOW.plusSeconds(600));

        WorkflowNodeExecutionResult result = resolver.resolve(toolNode()).orElseThrow()
                .execute(context(toolNode()));

        assertThat(result).isInstanceOfSatisfying(
                WorkflowNodeExecutionResult.TerminalFailure.class,
                failure -> {
                    assertThat(failure.errorCode())
                            .isEqualTo(AgentWorkflowToolNodeExecutorResolver.APPROVAL_REQUIRED_UNSUPPORTED);
                    assertThat(failure.safeSummary()).contains("APPROVAL");
                }
        );
    }

    @Test
    void mapsInvalidToolNodeConfigToSafeTerminalFailure() {
        WorkflowNodeTemplate invalid = node("lookup_company", WorkflowNodeType.TOOL, Map.of(
                "capabilityCode", "tenant.company.lookup",
                "capabilityVersion", 0,
                "sourceAppId", 999L,
                "appCode", "untrusted"
        ));

        WorkflowNodeExecutionResult result = resolver.resolve(invalid).orElseThrow()
                .execute(context(invalid));

        assertThat(result).isInstanceOfSatisfying(
                WorkflowNodeExecutionResult.TerminalFailure.class,
                failure -> {
                    assertThat(failure.errorCode()).isEqualTo(AgentWorkflowToolNodeExecutorResolver.CONFIG_INVALID);
                    assertThat(failure.safeSummary()).isEqualTo(AgentWorkflowToolNodeExecutorResolver.CONFIG_INVALID);
                }
        );
        assertThat(dispatcher.commands).isEmpty();
    }

    @Test
    void rejectsToolExecutionWhenTrustedRunAuthorityIsMissing() {
        AgentWorkflowToolNodeExecutorResolver missingAuthorityResolver =
                new AgentWorkflowToolNodeExecutorResolver(
                        dispatcher,
                        new FixedWorkflowInstanceRepository(new WorkflowInstance(101L, 202L, 303L, "generic_tool_flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 7, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64))),
                        new FixedWorkflowRunExecutionAuthorityRepository(null),
                        securityContexts,
                        OBJECT_MAPPER,
                        Clock.fixed(NOW, ZoneOffset.UTC)
                );

        assertThatThrownBy(() -> missingAuthorityResolver.resolve(toolNode()).orElseThrow()
                .execute(context(toolNode())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("execution authority");
        assertThat(dispatcher.commands).isEmpty();
    }

    private static WorkflowRunExecutionAuthority authority() {
        return new WorkflowRunExecutionAuthority(
                101L,
                202L,
                303L,
                new AgentRunIdentitySnapshot(
                        202L,
                        "trusted-app",
                        "Trusted App",
                        7L,
                        101L,
                        PrincipalType.SYS_USER,
                        71L,
                        AuthenticationMethod.BEARER,
                        81L,
                        "trusted-trace",
                        HASH,
                        HASH,
                        HASH,
                        HASH
                ),
                NOW
        );
    }

    private static SecurityContext trustedSecurityContext() {
        return new SecurityContext(
                new TenantContext(101L, "trusted-tenant", "BUSINESS", "Trusted Tenant", 3L),
                new AppContext(202L, "trusted-app", "Trusted App", 7L),
                Set.of(101L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 71L, "Trusted Operator", "INTERNAL"),
                Set.of("trusted-workflow-runner"),
                Set.of("agent:tool:trusted:execute"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trusted-trace",
                AuthenticationMethod.BEARER,
                81L
        );
    }

    private static WorkflowNodeExecutionContext context(WorkflowNodeTemplate node) {
        return new WorkflowNodeExecutionContext(101L, 303L, 404L, node.nodeKey(), node.nodeType(), Map.of(
                        "companyName", "Acme Limited",
                        "requestId", "REQ-1001"
                ), node.config(), Map.of(), 1, java.time.Instant.parse("2026-09-01T00:00:00Z"));
    }

    private static WorkflowNodeTemplate toolNode() {
        return node("lookup_company", WorkflowNodeType.TOOL, Map.ofEntries(
                Map.entry("capabilityCode", "tenant.company.lookup"),
                Map.entry("capabilityVersion", 3),
                Map.entry("principalType", "SYS_USER"),
                Map.entry("principalId", 31L),
                Map.entry("authenticationMethod", "BEARER"),
                Map.entry("sessionId", 41L),
                Map.entry("roleCodes", List.of("workflow-runner")),
                Map.entry("permissionCodes", List.of("agent:tool:company:read")),
                Map.entry("arguments", Map.of("source", "workflow")),
                Map.entry("argumentRefs", Map.of(
                        "name", "companyName",
                        "requestId", "requestId"
                )),
                Map.entry("approvalExpiresSeconds", 900),
                Map.entry("successPorts", List.of("ok")),
                Map.entry("sourceAppId", 999L),
                Map.entry("appCode", "untrusted")
        ));
    }

    private static WorkflowNodeTemplate node(
            String key,
            WorkflowNodeType nodeType,
            Map<String, Object> config
    ) {
        return new WorkflowNodeTemplate(
                key,
                key,
                nodeType,
                WorkflowOwnerType.PLATFORM,
                key,
                10,
                true,
                Map.of(),
                Map.of(),
                config,
                Map.of()
        );
    }

    private static final class CapturingToolDispatcher implements AgentWorkflowToolCapabilityDispatcher {

        private final List<CapabilityDispatchCommand> commands = new ArrayList<>();
        private CapabilityDispatchResult nextResult = new CapabilityRejected(404L, "UNCONFIGURED", "UNCONFIGURED");
        private RuntimeException failure;

        @Override
        public CapabilityDispatchResult dispatch(CapabilityDispatchCommand command) {
            commands.add(command);
            if (failure != null) {
                throw failure;
            }
            return nextResult;
        }
    }

    private static final class FixedWorkflowInstanceRepository implements WorkflowInstanceRepository {
        @Override
        public io.saasforge.workflow.core.WorkflowInstancePage page(io.saasforge.workflow.core.WorkflowInstancePageQuery query) {
            throw new AssertionError("Unused test capability: WorkflowInstanceRepository.page");
        }
        @Override
        public boolean existsActiveByTemplate(Long sourceAppId, Long tenantId, String flowCode, int flowVersion) {
            throw new AssertionError("Unused test capability: WorkflowInstanceRepository.existsActiveByTemplate");
        }
        @Override
        public boolean existsActiveByAppTemplate(Long sourceAppId, String flowCode, int flowVersion) {
            throw new AssertionError("Unused test capability: WorkflowInstanceRepository.existsActiveByAppTemplate");
        }






        private final WorkflowInstance instance;

        private FixedWorkflowInstanceRepository(WorkflowInstance instance) {
            this.instance = instance;
        }

        @Override
        public void save(WorkflowInstance instance) {
            throw new UnsupportedOperationException("read-only test repository");
        }

        @Override
        public Optional<WorkflowInstance> findById(Long instanceId) {
            return this.instance.instanceId().equals(instanceId) ? Optional.of(this.instance) : Optional.empty();
        }

        @Override
        public Optional<WorkflowInstance> findById(Long tenantId, Long instanceId) {
            return this.instance.tenantId().equals(tenantId) && this.instance.instanceId().equals(instanceId)
                    ? Optional.of(this.instance)
                    : Optional.empty();
        }

        @Override
        public Optional<WorkflowInstance> findByIdForUpdate(Long tenantId, Long instanceId) {
            return findById(tenantId, instanceId);
        }
    }

    private static final class FixedWorkflowRunExecutionAuthorityRepository
            implements WorkflowRunExecutionAuthorityRepository {

        private final WorkflowRunExecutionAuthority authority;

        private FixedWorkflowRunExecutionAuthorityRepository(WorkflowRunExecutionAuthority authority) {
            this.authority = authority;
        }

        @Override
        public void insert(WorkflowRunExecutionAuthority authority) {
            throw new UnsupportedOperationException("read-only test repository");
        }

        @Override
        public Optional<WorkflowRunExecutionAuthority> find(
                Long tenantId,
                Long sourceAppId,
                Long workflowInstanceId
        ) {
            return Optional.ofNullable(authority)
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.sourceAppId().equals(sourceAppId))
                    .filter(value -> value.workflowInstanceId().equals(workflowInstanceId));
        }
    }

    private static final class CapturingCurrentSecurityContextResolver
            implements AgentCurrentSecurityContextResolver {

        private final SecurityContext context;
        private final List<AgentRunIdentitySnapshot> snapshots = new ArrayList<>();

        private CapturingCurrentSecurityContextResolver(SecurityContext context) {
            this.context = context;
        }

        @Override
        public SecurityContext resolve(AgentRunIdentitySnapshot snapshot) {
            snapshots.add(snapshot);
            return context;
        }
    }
}
