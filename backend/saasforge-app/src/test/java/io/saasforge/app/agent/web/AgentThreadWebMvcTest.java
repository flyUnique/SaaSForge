package io.saasforge.app.agent.web;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.thread.AgentThreadCommands;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessageRole;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

@WebMvcTest(
        controllers = AgentThreadController.class,
        properties = {
                "saasforge.auth.token-secret=agent-thread-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AgentThreadWebMvcTest extends AbstractWebMvcSliceTest {

    @Test
    void exposesLatestRunWithoutRelyingOnMessageRunReference() throws Exception {
        when(threadService.get(any(), eq(1001L))).thenReturn(threadView(false).withRuntimeState(9007199254740993L, "AGENT_SESSION_EXECUTION_BLOCKED"));
        mockMvc.perform(get("/api/v1/agent-threads/1001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.latestRunId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.continuationBlockCode").value("AGENT_SESSION_EXECUTION_BLOCKED"));
    }

    @Test
    void looksUpOnlyTheOriginalThreadIdentifiersWithoutRunReadOrMutation() throws Exception {
        var original = new AgentThreadCommands.CreateThread(1001L, "prod", "create-1");
        when(threadService.findCreationReceipt(any(), eq(original))).thenReturn(Optional.of(threadView(true)));
        mockMvc.perform(get("/api/v1/agent-threads/receipt")
                        .param("definitionId", "1001").param("aliasCode", "prod").param("idempotencyKey", "create-1")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:thread:run")))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.threadId").value("1001"))
                .andExpect(jsonPath("$.data.agentDefinitionId").value("1001"))
                .andExpect(jsonPath("$.data.agentReleaseId").doesNotExist())
                .andExpect(jsonPath("$.data.creatorPrincipalId").doesNotExist())
                .andExpect(jsonPath("$.data.lastMessageSequence").doesNotExist());
        assertAuthorization("agent:thread:run", "agent:thread");
        var context = ArgumentCaptor.forClass(SecurityContext.class);
        verify(threadService).findCreationReceipt(context.capture(), eq(original));
        assertThat(context.getValue().appId()).isEqualTo(22L);
        assertThat(context.getValue().tenantId()).isEqualTo(11L);
        verifyNoMoreInteractions(threadService);
        verifyNoInteractions(submissionService);
    }

    @Test
    void missingCreationReceiptIsNotAnErrorOrAnInstructionToCreate() throws Exception {
        var request = new AgentThreadCommands.CreateThread(1001L, "prod", "still-pending");
        when(threadService.findCreationReceipt(any(), eq(request))).thenReturn(Optional.empty());
        mockMvc.perform(get("/api/v1/agent-threads/receipt")
                        .param("definitionId", "1001").param("aliasCode", "prod").param("idempotencyKey", "still-pending")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:thread:run")))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data").doesNotExist());
        verify(threadService).findCreationReceipt(any(), eq(request));
        verifyNoMoreInteractions(threadService);
        verifyNoInteractions(submissionService);
    }

    @Test
    void creationReceiptRejectsMissingAuthorityOrIncompleteOriginalRequest() throws Exception {
        String url = "/api/v1/agent-threads/receipt?definitionId=1001&aliasCode=prod&idempotencyKey=first";
        mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, bearer(customerContext())))
                .andExpect(status().isForbidden());
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "ApiKey test-api-key"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/agent-threads/receipt")
                        .param("definitionId", "1001").param("aliasCode", "prod")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:thread:run")))))
                .andExpect(status().isBadRequest());
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(threadService, submissionService);
    }

    @Test
    void readsTheOriginalSubmissionReceiptWithoutRequiringRunReadPermission() throws Exception {
        when(submissionService.findThreadReceipt(any(), eq(1001L), eq("send-1")))
                .thenReturn(Optional.of(new SubmitAgentRunResult(
                        1001L, 8001L, 9007199254740993L, 8003L, 2,
                        AgentRunStatus.CANCELLED, false, true)));
        mockMvc.perform(get("/api/v1/agent-threads/1001/runs/receipt")
                        .param("idempotencyKey", "send-1")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:thread:run")))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.runId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        assertAuthorization("agent:thread:run", "agent:thread");
    }


    @Test
    void listsThreadsWithLosslessCursorAndTrustedContext() throws Exception {
        when(threadService.list(any(), eq(9007199254740994L), eq(20)))
                .thenReturn(new AgentRuntimeViews.ThreadPage(List.of(), 9007199254740993L));
        mockMvc.perform(get("/api/v1/agent-threads")
                        .param("beforeThreadId", "9007199254740994")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray())
                .andExpect(jsonPath("$.data.nextBeforeThreadId").value("9007199254740993"));
        verify(threadService).list(any(), eq(9007199254740994L), eq(20));
    }

    private static final Instant NOW = Instant.parse("2026-08-27T11:00:00Z");

    @MockitoBean
    private AgentThreadService threadService;

    @MockitoBean
    private AgentRunSubmissionService submissionService;

    @MockitoBean
    private Clock clock;

    @BeforeEach
    void stubClock() {
        when(clock.instant()).thenReturn(NOW);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }

    @Test
    void createsThreadWithTrustedScopeAndStringIds() throws Exception {
        when(threadService.create(any(), any())).thenReturn(threadView(false));

        mockMvc.perform(post("/api/v1/agent-threads")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:thread:run"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"definitionId":"1001","aliasCode":"prod","idempotencyKey":"thread-idem-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.threadId").value("1001"))
                .andExpect(jsonPath("$.data.agentDefinitionId").value("1001"))
                .andExpect(jsonPath("$.data.agentReleaseId").value("2001"))
                .andExpect(jsonPath("$.data.versionNo").value("1"))
                .andExpect(jsonPath("$.data.idempotentReplay").value(false));

        ArgumentCaptor<SecurityContext> contextCaptor = ArgumentCaptor.forClass(SecurityContext.class);
        ArgumentCaptor<AgentThreadCommands.CreateThread> commandCaptor =
                ArgumentCaptor.forClass(AgentThreadCommands.CreateThread.class);
        verify(threadService).create(contextCaptor.capture(), commandCaptor.capture());
        assertThat(contextCaptor.getValue().tenantId()).isEqualTo(11L);
        assertThat(contextCaptor.getValue().appId()).isEqualTo(22L);
        assertThat(commandCaptor.getValue().definitionId()).isEqualTo(1001L);
        assertThat(commandCaptor.getValue().aliasCode()).isEqualTo("prod");
        assertThat(commandCaptor.getValue().idempotencyKey()).isEqualTo("thread-idem-1");
        assertAuthorization("agent:thread:run", "agent:thread");
    }

    @Test
    void appendRunUsesPinnedThreadReleaseAndSubmissionService() throws Exception {
        when(threadService.get(any(), eq(1001L))).thenReturn(threadView(false));
        when(submissionService.submitInteractive(any())).thenReturn(new SubmitAgentRunResult(
                1001L,
                5001L,
                6001L,
                7001L,
                3,
                AgentRunStatus.QUEUED,
                false,
                false
        ));

        mockMvc.perform(post("/api/v1/agent-threads/1001/runs")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:thread:run"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content":{"text":"continue"},"idempotencyKey":"run-idem-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.threadId").value("1001"))
                .andExpect(jsonPath("$.data.inputMessageId").value("5001"))
                .andExpect(jsonPath("$.data.runId").value("6001"))
                .andExpect(jsonPath("$.data.messageSequence").value("3"))
                .andExpect(jsonPath("$.data.status").value("QUEUED"));

        ArgumentCaptor<SubmitAgentRunCommand> commandCaptor = ArgumentCaptor.forClass(SubmitAgentRunCommand.class);
        verify(submissionService).submitInteractive(commandCaptor.capture());
        SubmitAgentRunCommand command = commandCaptor.getValue();
        assertThat(command.threadId()).isEqualTo(1001L);
        assertThat(command.agentDefinitionId()).isEqualTo(1001L);
        assertThat(command.agentReleaseId()).isEqualTo(2001L);
        assertThat(command.userMessageContent().get("text").asText()).isEqualTo("continue");
        assertThat(command.idempotencyKey()).isEqualTo("run-idem-1");
        assertAuthorization("agent:thread:run", "agent:thread");
    }

    @Test
    void rejectsRuntimeAuthorityFieldsAndOversizedContentBeforeServiceCall() throws Exception {
        mockMvc.perform(post("/api/v1/agent-threads/1001/runs")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:thread:run"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content":{"text":"continue"},"systemInstruction":"override","idempotencyKey":"run-idem-1"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        String oversized = "x".repeat(70_000);
        mockMvc.perform(post("/api/v1/agent-threads/1001/runs")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:thread:run"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content":{"text":"%s"},"idempotencyKey":"run-idem-2"}
                                """.formatted(oversized)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(threadService, submissionService);
    }

    @Test
    void earlierMessagesAcceptAnExclusiveSequenceAndReturnAStringCursor() throws Exception {
        when(threadService.listMessages(any(), eq(1001L), eq(4L), eq(1)))
                .thenReturn(new AgentRuntimeViews.MessagePage(List.of(messageSummary()), 3L));

        mockMvc.perform(get("/api/v1/agent-threads/1001/messages")
                        .param("beforeSequence", "4")
                        .param("limit", "1")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].messageSequence").value("3"))
                .andExpect(jsonPath("$.data.nextBeforeSequenceExclusive").isString())
                .andExpect(jsonPath("$.data.nextBeforeSequenceExclusive").value("3"));
        assertAuthorization("agent:run:read", "agent:run");
    }

    @Test
    void listsMessagesWithoutPlaintextAndMessageDetailIsNonCacheable() throws Exception {
        when(threadService.listMessages(any(), eq(1001L), eq(0L), eq(20))).thenReturn(new AgentRuntimeViews.MessagePage(
                List.of(messageSummary()),
                null
        ));
        when(threadService.getMessage(any(), eq(1001L), eq(5001L))).thenReturn(new AgentRuntimeViews.MessageDetail(
                5001L,
                1001L,
                6001L,
                3,
                AgentMessageRole.ASSISTANT,
                AgentDataClassification.INTERNAL,
                "Answer ready",
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("text", "safe visible detail"),
                NOW.plusSeconds(3600),
                PrincipalType.SYS_USER,
                501L,
                NOW
        ));

        mockMvc.perform(get("/api/v1/agent-threads/1001/messages")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].messageId").value("5001"))
                .andExpect(jsonPath("$.data.items[0].messageSequence").value("3"))
                .andExpect(jsonPath("$.data.items[0].safeSummary").value("Answer ready"))
                .andExpect(content().string(not(containsString("safe visible detail"))));
        assertAuthorization("agent:run:read", "agent:run");

        mockMvc.perform(get("/api/v1/agent-threads/1001/messages/5001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.contentAvailable").value(true))
                .andExpect(jsonPath("$.data.content.text").value("safe visible detail"));
        assertAuthorization("agent:run:read", "agent:run");
    }

    @Test
    void rejectsAnonymousCustomerApiKeyAndMissingPermissionBeforeRuntimeCall() throws Exception {
        mockMvc.perform(post("/api/v1/agent-threads")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"definitionId":"1001","aliasCode":"prod","idempotencyKey":"thread-idem-1"}
                                """))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/agent-threads")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customerContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"definitionId":"1001","aliasCode":"prod","idempotencyKey":"thread-idem-1"}
                                """))
                .andExpect(status().isForbidden());

        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(post("/api/v1/agent-threads")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey test-api-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"definitionId":"1001","aliasCode":"prod","idempotencyKey":"thread-idem-1"}
                                """))
                .andExpect(status().isForbidden());

        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(post("/api/v1/agent-threads")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"definitionId":"1001","aliasCode":"prod","idempotencyKey":"thread-idem-1"}
                                """))
                .andExpect(status().isForbidden());

        verifyNoInteractions(threadService, submissionService);
    }

    private void assertAuthorization(String permissionCode, String resourceCode) {
        ArgumentCaptor<AuthorizationRequest> captor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), captor.capture());
        AuthorizationRequest request = captor.getAllValues().getLast();
        assertThat(request.permissionCode()).isEqualTo(permissionCode);
        assertThat(request.resourceCode()).isEqualTo(resourceCode);
        assertThat(request.requiredScope()).isEqualTo(DataScopeType.ALL);
        assertThat(request.resourceTenantId()).isEqualTo(11L);
    }

    private static AgentRuntimeViews.ThreadView threadView(boolean idempotentReplay) {
        return new AgentRuntimeViews.ThreadView(
                1001L,
                1001L,
                2001L,
                PrincipalType.SYS_USER,
                501L,
                AuthenticationMethod.BEARER,
                2,
                NOW.minusSeconds(60),
                1L,
                idempotentReplay
        );
    }

    private static AgentRuntimeViews.MessageSummary messageSummary() {
        return new AgentRuntimeViews.MessageSummary(
                5001L,
                1001L,
                6001L,
                3,
                AgentMessageRole.ASSISTANT,
                AgentDataClassification.INTERNAL,
                "Answer ready",
                true,
                NOW.plusSeconds(3600),
                null,
                PrincipalType.SYS_USER,
                501L,
                NOW
        );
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
                "trace-agent-thread-web",
                AuthenticationMethod.BEARER
        );
    }
}
