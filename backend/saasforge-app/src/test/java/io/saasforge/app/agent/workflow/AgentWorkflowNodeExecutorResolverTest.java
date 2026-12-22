package io.saasforge.app.agent.workflow;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthority;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionContext;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentWorkflowNodeExecutorResolverTest {

    private static final String HEX_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String HEX_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String HEX_C = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc";
    private static final String HEX_D = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd";
    private static final Instant NOW = Instant.parse("2026-08-27T02:15:30Z");

    @Test
    void submitsAgentRunFromPersistedWorkflowScope() {
        AgentRunSubmissionService submissions = mock(AgentRunSubmissionService.class);
        when(submissions.submit(any(SubmitAgentRunCommand.class))).thenReturn(new SubmitAgentRunResult(
                701L,
                801L,
                501L,
                601L,
                3,
                AgentRunStatus.QUEUED,
                false,
                false
        ));
        AgentWorkflowNodeExecutorResolver resolver = new AgentWorkflowNodeExecutorResolver(
                submissions,
                new FixedWorkflowInstanceRepository(new WorkflowInstance(101L, 202L, 303L, "kyc_review", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64))),
                new FixedWorkflowRunExecutionAuthorityRepository(authority()),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        WorkflowNodeExecutionResult result = resolver.resolve(agentNode()).orElseThrow()
                .execute(new WorkflowNodeExecutionContext(101L, 303L, 404L, "agent_review", WorkflowNodeType.AGENT, Map.of("orderId", "ORD-1001"), agentNode().config(), Map.of(), 2, java.time.Instant.parse("2026-09-01T00:00:00Z")));

        ArgumentCaptor<SubmitAgentRunCommand> commandCaptor = ArgumentCaptor.forClass(SubmitAgentRunCommand.class);
        org.mockito.Mockito.verify(submissions).submit(commandCaptor.capture());
        SubmitAgentRunCommand command = commandCaptor.getValue();
        assertThat(command.scope()).isEqualTo(new AgentRuntimeScope(101L, 202L));
        assertThat(command.threadId()).isEqualTo(13L);
        assertThat(command.agentDefinitionId()).isEqualTo(11L);
        assertThat(command.agentReleaseId()).isEqualTo(12L);
        assertThat(command.principalType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(command.principalId()).isEqualTo(71L);
        assertThat(command.authenticationMethod()).isEqualTo(AuthenticationMethod.BEARER);
        assertThat(command.sessionId()).isEqualTo(81L);
        assertThat(command.appCode()).isEqualTo("trusted-app");
        assertThat(command.appName()).isEqualTo("Trusted App");
        assertThat(command.appVersion()).isEqualTo(7L);
        assertThat(command.traceId()).isEqualTo("trusted-trace");
        assertThat(command.roleDigest()).isEqualTo(HEX_D);
        assertThat(command.permissionDigest()).isEqualTo(HEX_C);
        assertThat(command.dataScopeDigest()).isEqualTo(HEX_B);
        assertThat(command.orgContextDigest()).isEqualTo(HEX_A);
        assertThat(command.idempotencyKey())
                .isEqualTo("workflow-agent:tenant:101:app:202:instance:303:node-run:404:attempt:2");
        assertThat(command.asyncJobMetadata()).containsEntry("origin", "WORKFLOW")
                .containsEntry("workflowInstanceId", "303")
                .containsEntry("workflowNodeRunId", "404")
                .containsEntry("workflowNodeKey", "agent_review")
                .containsEntry("workflowAttemptNo", "2");
        assertThat(command.requestHash()).matches("[0-9a-f]{64}");
        assertThat(command.dataClassification()).isEqualTo(AgentDataClassification.INTERNAL);
        assertThat(command.safeSummary()).isEqualTo("Workflow agent review");
        assertThat(command.retentionExpiresAt()).isEqualTo(NOW.plusSeconds(86_400));
        assertThat(command.deadlineAt()).isEqualTo(NOW.plusSeconds(600));

        JsonNode message = command.userMessageContent();
        assertThat(message.at("/workflow/instanceId").asText()).isEqualTo("303");
        assertThat(message.at("/workflow/nodeRunId").asText()).isEqualTo("404");
        assertThat(message.at("/workflow/nodeKey").asText()).isEqualTo("agent_review");
        assertThat(message.at("/workflow/attemptNo").asInt()).isEqualTo(2);
        assertThat(message.at("/inputRefs/orderId").asText()).isEqualTo("ORD-1001");
        assertThat(message.at("/instruction").asText()).isEqualTo("Review the KYC risk");

        assertThat(result).isInstanceOf(WorkflowNodeExecutionResult.WaitingSignal.class);
        WorkflowNodeExecutionResult.WaitingSignal waiting = (WorkflowNodeExecutionResult.WaitingSignal) result;
        assertThat(waiting.signalType()).isEqualTo("agent.run.completed");
        assertThat(waiting.correlationKey()).isEqualTo("501");
        assertThat(waiting.deadline()).isEqualTo(NOW.plusSeconds(600));
        assertThat(waiting.inputSchema()).containsEntry("runId", "501")
                .containsEntry("threadId", "701")
                .containsEntry("asyncJobId", "601")
                .containsEntry("runStatus", "QUEUED");
    }

    @Test
    void rejectsAgentExecutionWhenTrustedRunAuthorityIsMissing() {
        AgentRunSubmissionService submissions = mock(AgentRunSubmissionService.class);
        AgentWorkflowNodeExecutorResolver resolver = new AgentWorkflowNodeExecutorResolver(
                submissions,
                new FixedWorkflowInstanceRepository(new WorkflowInstance(101L, 202L, 303L, "kyc_review", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64))),
                new FixedWorkflowRunExecutionAuthorityRepository(null),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> resolver.resolve(agentNode()).orElseThrow().execute(new WorkflowNodeExecutionContext(101L, 303L, 404L, "agent_review", WorkflowNodeType.AGENT, Map.of(), agentNode().config(), Map.of(), 1, java.time.Instant.parse("2026-09-01T00:00:00Z"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("execution authority");
        org.mockito.Mockito.verifyNoInteractions(submissions);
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
                        HEX_D,
                        HEX_C,
                        HEX_B,
                        HEX_A
                ),
                NOW
        );
    }

    private static WorkflowNodeTemplate agentNode() {
        return new WorkflowNodeTemplate(
                "agent_review",
                "Agent Review",
                WorkflowNodeType.AGENT,
                WorkflowOwnerType.PLATFORM,
                "agent-review",
                20,
                true,
                Map.of(),
                Map.of(),
                Map.ofEntries(
                        Map.entry("agentDefinitionId", 11L),
                        Map.entry("agentReleaseId", 12L),
                        Map.entry("threadId", 13L),
                        Map.entry("principalType", "SYS_USER"),
                        Map.entry("principalId", 31L),
                        Map.entry("authenticationMethod", "BEARER"),
                        Map.entry("sessionId", 41L),
                        Map.entry("roleDigest", HEX_A),
                        Map.entry("permissionDigest", HEX_B),
                        Map.entry("dataScopeDigest", HEX_C),
                        Map.entry("orgContextDigest", HEX_D),
                        Map.entry("dataClassification", "INTERNAL"),
                        Map.entry("safeSummary", "Workflow agent review"),
                        Map.entry("deadlineSeconds", 600),
                        Map.entry("retentionSeconds", 86_400),
                        Map.entry("instruction", "Review the KYC risk"),
                        Map.entry("sourceAppId", 999L),
                        Map.entry("appCode", "untrusted")
                ),
                Map.of()
        );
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
}
