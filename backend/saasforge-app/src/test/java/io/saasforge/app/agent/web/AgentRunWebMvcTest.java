package io.saasforge.app.agent.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunReplayCommand;
import io.saasforge.agent.application.AgentRunReplayResult;
import io.saasforge.agent.application.AgentRunReplayService;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.application.query.AgentRuntimeQueries;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.runtime.AgentRunCancellationResult;
import io.saasforge.agent.application.runtime.AgentRunCancellationService;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunReplay;
import io.saasforge.agent.core.run.AgentRunReplayMode;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStepStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@WebMvcTest(
        controllers = AgentRunController.class,
        properties = {
            "saasforge.auth.token-secret=agent-run-web-test-secret-with-enough-length",
            "saasforge.auth.token-ttl=30m"
        })
class AgentRunWebMvcTest extends AbstractWebMvcSliceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-27T12:00:00Z");
    private static final String HASH =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @MockitoBean private AgentRuntimeQueryService queryService;

    @MockitoBean private AgentRunCancellationService cancellationService;

    @MockitoBean private AgentRunReplayService replayService;

    @Test
    void listsRunsWithSafeFieldsAndStringIds() throws Exception {
        when(queryService.listRuns(any(), any()))
                .thenReturn(
                        new AgentRuntimeViews.RunPage(
                                List.of(runSummary(AgentRunStatus.RUNNING, false)), null));

        mockMvc.perform(
                        get("/api/v1/agent-runs")
                                .param("status", "RUNNING")
                                .param("limit", "20")
                                .param("beforeRunId", "9000")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].runId").value("6001"))
                .andExpect(jsonPath("$.data.items[0].threadId").value("1001"))
                .andExpect(jsonPath("$.data.items[0].status").value("RUNNING"))
                .andExpect(jsonPath("$.data.items[0].lastEventSequence").value("9"))
                .andExpect(jsonPath("$.data.items[0].traceId").value("trace-run"))
                .andExpect(content().string(not(containsString("roleDigest"))))
                .andExpect(content().string(not(containsString(HASH))));

        ArgumentCaptor<AgentRuntimeQueries.Runs> queryCaptor =
                ArgumentCaptor.forClass(AgentRuntimeQueries.Runs.class);
        verify(queryService).listRuns(any(), queryCaptor.capture());
        assertThat(queryCaptor.getValue().statuses()).containsExactly(AgentRunStatus.RUNNING);
        assertThat(queryCaptor.getValue().beforeRunIdExclusive()).isEqualTo(9000L);
        assertAuthorization("agent:run:read", "agent:run");
    }

    @Test
    void listsRunsAcrossAllStatusesWhenStatusFilterIsOmitted() throws Exception {
        when(queryService.listRuns(any(), any()))
                .thenReturn(new AgentRuntimeViews.RunPage(List.of(), null));

        mockMvc.perform(
                        get("/api/v1/agent-runs")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray());

        ArgumentCaptor<AgentRuntimeQueries.Runs> queryCaptor =
                ArgumentCaptor.forClass(AgentRuntimeQueries.Runs.class);
        verify(queryService).listRuns(any(), queryCaptor.capture());
        assertThat(queryCaptor.getValue().statuses())
                .containsExactlyInAnyOrderElementsOf(EnumSet.allOf(AgentRunStatus.class));
        assertAuthorization("agent:run:read", "agent:run");
    }

    @Test
    void getsRunDetailWithSafeObservationsAndNoRuntimeCheckpointContract() throws Exception {
        when(queryService.getRun(any(), eq(6001L))).thenReturn(runDetail());

        mockMvc.perform(
                        get("/api/v1/agent-runs/6001")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run.runId").value("6001"))
                .andExpect(jsonPath("$.data.run.approvalNeeded").value(true))
                .andExpect(jsonPath("$.data.steps[0].stepId").value("4001"))
                .andExpect(jsonPath("$.data.toolCalls[0].toolCallId").value("5001"))
                .andExpect(
                        jsonPath("$.data.toolCalls[0].capabilityCode").value("platform.todo.create"))
                .andExpect(jsonPath("$.data.toolCalls[0].approvalId").value("7001"))
                .andExpect(jsonPath("$.data.checkpoint").doesNotExist())
                .andExpect(jsonPath("$.data.result").doesNotExist())
                .andExpect(content().string(not(containsString("storedArguments"))))
                .andExpect(content().string(not(containsString("identitySnapshot"))))
                .andExpect(content().string(not(containsString(HASH))));
        assertAuthorization("agent:run:read", "agent:run");
    }

    @Test
    void acceptedResultExposesStringIdsWithoutSdkState() throws Exception {
        when(queryService.getRun(any(), eq(6001L)))
                .thenReturn(
                        new AgentRuntimeViews.RunDetail(
                                runSummary(AgentRunStatus.SUCCEEDED, false),
                                List.of(),
                                List.of(),
                                new AgentRuntimeViews.ResultView(
                                        2098227000000000001L,
                                        6001L,
                                        2098227000000000002L,
                                        2098227000000000003L,
                                        9007199254740995L,
                                        HASH,
                                        NOW)));
        mockMvc.perform(
                        get("/api/v1/agent-runs/6001")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result.finalMessageId").value("2098227000000000002"))
                .andExpect(
                        jsonPath("$.data.result.modelObservationId").value("2098227000000000003"))
                .andExpect(jsonPath("$.data.result.finalDigest").value(HASH))
                .andExpect(jsonPath("$.data.checkpoint").doesNotExist())
                .andExpect(jsonPath("$.data.result.sessionId").doesNotExist())
                .andExpect(jsonPath("$.data.result.stateRevision").value("9007199254740995"));
    }

    @Test
    void cancelFirstVerifiesRunVisibilityThenCallsCancellationService() throws Exception {
        AgentRun cancelled = cancellationRun();
        when(queryService.getRun(any(), eq(6001L))).thenReturn(runDetail());
        when(cancellationService.request(any(), eq(6001L), eq("cancel-idem-1")))
                .thenReturn(new AgentRunCancellationResult(cancelled, true));

        mockMvc.perform(
                        post("/api/v1/agent-runs/6001/cancel")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(agentContext(Set.of("agent:run:cancel"))))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"idempotencyKey":"cancel-idem-1"}
                                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.data.run.runId").value("6001"))
                .andExpect(jsonPath("$.data.run.status").value("CANCEL_REQUESTED"));

        InOrder inOrder = inOrder(queryService, cancellationService);
        inOrder.verify(queryService).getRun(any(), eq(6001L));
        inOrder.verify(cancellationService).request(any(), eq(6001L), eq("cancel-idem-1"));
        assertAuthorization("agent:run:cancel", "agent:run");
    }

    @Test
    void replaysTerminalRunWithTrustedCallerAndStringIds() throws Exception {
        AgentRunReplay replay =
                new AgentRunReplay(
                        9001L,
                        SCOPE,
                        6001L,
                        6002L,
                        AgentRunReplayMode.FORK,
                        "replay-idem-1",
                        PrincipalType.SYS_USER,
                        100L,
                        NOW);
        when(replayService.replay(any(), eq(6001L), any()))
                .thenReturn(
                        new AgentRunReplayResult(
                                replay,
                                new SubmitAgentRunResult(
                                        1002L,
                                        5002L,
                                        6002L,
                                        7002L,
                                        1,
                                        AgentRunStatus.QUEUED,
                                        true,
                                        false)));

        mockMvc.perform(
                        post("/api/v1/agent-runs/6001/replays")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        bearer(agentContext(Set.of("agent:run:replay"))))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
{"idempotencyKey":"replay-idem-1","content":{"text":"try another path"}}
"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.replayId").value("9001"))
                .andExpect(jsonPath("$.data.sourceRunId").value("6001"))
                .andExpect(jsonPath("$.data.replayRunId").value("6002"))
                .andExpect(jsonPath("$.data.mode").value("FORK"))
                .andExpect(jsonPath("$.data.submission.runId").value("6002"));

        ArgumentCaptor<AgentRunReplayCommand> commandCaptor =
                ArgumentCaptor.forClass(AgentRunReplayCommand.class);
        verify(replayService).replay(any(), eq(6001L), commandCaptor.capture());
        assertThat(commandCaptor.getValue().idempotencyKey()).isEqualTo("replay-idem-1");
        assertThat(commandCaptor.getValue().content().path("text").asText())
                .isEqualTo("try another path");
        assertAuthorization("agent:run:replay", "agent:run");
    }

    @Test
    void aReplayWithoutReplacementInputIsNotTreatedAsAFork() throws Exception {
        var replay = new AgentRunReplay(9001L, SCOPE, 6001L, 6002L, AgentRunReplayMode.REPLAY,
                "replay-only", PrincipalType.SYS_USER, 100L, NOW);
        when(replayService.replay(any(), eq(6001L), any())).thenReturn(new AgentRunReplayResult(replay, null));
        mockMvc.perform(post("/api/v1/agent-runs/6001/replays")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:replay"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"replay-only\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mode").value("REPLAY"));
        var command = ArgumentCaptor.forClass(AgentRunReplayCommand.class);
        verify(replayService).replay(any(), eq(6001L), command.capture());
        assertThat(command.getValue().content()).isNull();
    }

    @Test
    void readsReplayReceiptWithReplayPermissionWithoutCachingOrResubmitting() throws Exception {
        var receipt = new AgentRunReplay(9001L, SCOPE, 6001L, 6002L, AgentRunReplayMode.REPLAY,
                "request-key", PrincipalType.SYS_USER, 100L, NOW);
        when(replayService.findReceipt(any(), eq(6001L), eq("request-key"))).thenReturn(Optional.of(receipt));
        var token = bearer(agentContext(Set.of("agent:run:replay")));
        mockMvc.perform(get("/api/v1/agent-runs/6001/replays/receipt")
                        .param("idempotencyKey", "request-key").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.sourceRunId").value("6001"))
                .andExpect(jsonPath("$.data.replayRunId").value("6002"))
                .andExpect(jsonPath("$.data.idempotencyKey").doesNotExist());
        mockMvc.perform(get("/api/v1/agent-runs/6001/replays/receipt")
                        .param("idempotencyKey", "missing").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data").doesNotExist());
        assertAuthorization("agent:run:replay", "agent:run");
        verify(replayService, org.mockito.Mockito.never()).replay(any(), any(), any());
    }

    @Test
    void deniesReceiptWithoutTheReplayPermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get("/api/v1/agent-runs/6001/replays/receipt").param("idempotencyKey", "key")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(queryService, cancellationService, replayService);
    }

    @Test
    void rejectsUnauthorizedAndMissingPermissionBeforeRuntimeCall() throws Exception {
        mockMvc.perform(get("/api/v1/agent-runs")).andExpect(status().isUnauthorized());

        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(
                        get("/api/v1/agent-runs")
                                .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of()))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(queryService, cancellationService, replayService);
    }

    private void assertAuthorization(String permissionCode, String resourceCode) {
        ArgumentCaptor<AuthorizationRequest> captor =
                ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce())
                .authorize(any(), captor.capture());
        AuthorizationRequest request = captor.getAllValues().getLast();
        assertThat(request.permissionCode()).isEqualTo(permissionCode);
        assertThat(request.resourceCode()).isEqualTo(resourceCode);
        assertThat(request.requiredScope()).isEqualTo(DataScopeType.ALL);
        assertThat(request.resourceTenantId()).isEqualTo(11L);
    }

    private static AgentRuntimeViews.RunDetail runDetail() {
        return new AgentRuntimeViews.RunDetail(
                runSummary(AgentRunStatus.WAITING_APPROVAL, true),
                List.of(
                        new AgentRuntimeViews.StepView(
                                4001L,
                                6001L,
                                1,
                                AgentRunStepType.TOOL,
                                AgentRunStepStatus.WAITING,
                                null,
                                NOW.minusSeconds(30),
                                NOW.minusSeconds(29),
                                null,
                                2L)),
                List.of(
                        new AgentRuntimeViews.ToolCallView(
                                5001L,
                                6001L,
                                4001L,
                                8001L,
                                "platform.todo.create",
                                1,
                                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                                AgentApprovalMode.SINGLE,
                                AgentToolCallStatus.WAITING_APPROVAL,
                                7001L,
                                null,
                                NOW.minusSeconds(20),
                                null,
                                null,
                                1L)),
                null);
    }

    private static AgentRuntimeViews.RunSummary runSummary(
            AgentRunStatus status, boolean approvalNeeded) {
        return new AgentRuntimeViews.RunSummary(
                6001L,
                1001L,
                2001L,
                5001L,
                7001L,
                status,
                4001L,
                approvalNeeded,
                9L,
                null,
                null,
                NOW.minusSeconds(60),
                NOW.plusSeconds(900),
                NOW.minusSeconds(50),
                null,
                "trace-run",
                3L);
    }

    private static AgentRun cancellationRun() {
        return AgentRun.rehydrate(
                6001L,
                SCOPE,
                1001L,
                2001L,
                5001L,
                7001L,
                "run-idem-1",
                HASH,
                AgentRunStatus.CANCEL_REQUESTED,
                identitySnapshot(),
                NOW.minusSeconds(60),
                NOW.plusSeconds(900),
                NOW.minusSeconds(50),
                null,
                null,
                null,
                9L,
                4L);
    }

    private static AgentRunIdentitySnapshot identitySnapshot() {
        return new AgentRunIdentitySnapshot(
                SCOPE.sourceAppId(),
                "platform",
                "Platform Console",
                1L,
                SCOPE.tenantId(),
                PrincipalType.SYS_USER,
                501L,
                AuthenticationMethod.BEARER,
                8501L,
                "trace-run",
                HASH,
                HASH,
                HASH,
                HASH);
    }

    private static SecurityContext agentContext(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(11L, "admin-11", "ADMIN", "Admin 11", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                permissions,
                List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-run-web",
                AuthenticationMethod.BEARER);
    }
}
