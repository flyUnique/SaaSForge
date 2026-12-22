package io.saasforge.app.agent.web;

import io.saasforge.agent.application.approval.AgentApprovalService;
import io.saasforge.agent.application.approval.AgentApprovalPreview;
import io.saasforge.agent.application.approval.AgentApprovalPreviewService;
import io.saasforge.agent.application.query.AgentApprovalQueryService;
import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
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
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {AgentApprovalController.class, AgentApprovalPreviewController.class},
        properties = {
                "saasforge.auth.token-secret=agent-approval-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AgentApprovalWebMvcTest extends AbstractWebMvcSliceTest {

    private static final Instant NOW = Instant.parse("2026-08-27T16:00:00Z");

    @MockitoBean
    private AgentApprovalQueryService queryService;

    @MockitoBean
    private AgentApprovalService approvalService;

    @MockitoBean
    private AgentApprovalPreviewService previewService;

    @Test
    void returnsSafePreviewWithStringIdsAndDisablesBrowserCaching() throws Exception {
        when(previewService.get(any(), eq(7001L))).thenReturn(new AgentApprovalPreview(
                approvalDetail(AgentApprovalStatus.PENDING), "record.update", 2,
                PrincipalType.SYS_USER, 9007199254740993L,
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("target", "record-17"),
                true, true, false, "AGENT_APPROVAL_SELF_DECISION_FORBIDDEN"));
        mockMvc.perform(get("/api/v1/agent-approvals/7001/preview")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:approval:read")))))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.requesterId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.capabilityVersion").value("2"))
                .andExpect(jsonPath("$.data.arguments.target").value("record-17"))
                .andExpect(jsonPath("$.data.previewTruncated").value(true))
                .andExpect(jsonPath("$.data.canDecide").value(false));
        assertAuthorization("agent:approval:read", "agent:approval");
    }

    @Test
    void listsPendingApprovalsWithSafeFieldsAndStringIds() throws Exception {
        when(queryService.find(any(), any())).thenReturn(new AgentGovernanceViews.ApprovalPage(
                List.of(approvalSummary(AgentApprovalStatus.PENDING)),
                null
        ));

        mockMvc.perform(get("/api/v1/agent-approvals")
                        .param("afterApprovalId", "7000")
                        .param("limit", "20")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:approval:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].approvalId").value("7001"))
                .andExpect(jsonPath("$.data.items[0].runId").value("6001"))
                .andExpect(jsonPath("$.data.items[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data.items[0].frozenArgumentDigest").value("safe-digest"))
                .andExpect(content().string(not(containsString("payload"))))
                .andExpect(content().string(not(containsString("storedFrozenArguments"))));

        ArgumentCaptor<AgentGovernanceQueries.Approvals> queryCaptor =
                ArgumentCaptor.forClass(AgentGovernanceQueries.Approvals.class);
        verify(queryService).find(any(), queryCaptor.capture());
        assertThat(queryCaptor.getValue().afterApprovalIdExclusive()).isEqualTo(7000L);
        assertThat(queryCaptor.getValue().limit()).isEqualTo(20);
        assertAuthorization("agent:approval:read", "agent:approval");
    }

    @Test
    void getsApprovalDetailWithDecisionFactsOnly() throws Exception {
        when(queryService.get(any(), eq(7001L))).thenReturn(approvalDetail(AgentApprovalStatus.APPROVED));

        mockMvc.perform(get("/api/v1/agent-approvals/7001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:approval:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approval.approvalId").value("7001"))
                .andExpect(jsonPath("$.data.decisions[0].decisionEventId").value("decision-event-1"))
                .andExpect(jsonPath("$.data.decisions[0].actorId").value("601"))
                .andExpect(content().string(not(containsString("normalizedArguments"))));
        assertAuthorization("agent:approval:read", "agent:approval");
    }

    @Test
    void approvesUsingDecisionServiceAndTrustedContext() throws Exception {
        when(approvalService.decide(any(), any())).thenReturn(new AgentGovernanceViews.ApprovalDecisionResult(
                approvalDetail(AgentApprovalStatus.APPROVED),
                true,
                false
        ));

        mockMvc.perform(post("/api/v1/agent-approvals/7001/approve")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:approval:decide"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"decisionEventId":"decision-event-1","safeReason":"approved by ops"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.data.idempotentReplay").value(false))
                .andExpect(jsonPath("$.data.detail.approval.status").value("APPROVED"));

        ArgumentCaptor<AgentGovernanceQueries.DecideApproval> commandCaptor =
                ArgumentCaptor.forClass(AgentGovernanceQueries.DecideApproval.class);
        verify(approvalService).decide(any(), commandCaptor.capture());
        assertThat(commandCaptor.getValue().approvalId()).isEqualTo(7001L);
        assertThat(commandCaptor.getValue().decision()).isEqualTo(AgentApprovalDecisionValue.APPROVE);
        assertThat(commandCaptor.getValue().decisionEventId()).isEqualTo("decision-event-1");
        assertAuthorization("agent:approval:decide", "agent:approval");
    }

    @Test
    void rejectsApiKeyMissingPermissionAndUnknownFieldsBeforeServiceCall() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(post("/api/v1/agent-approvals/7001/approve")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey test-api-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"decisionEventId":"decision-event-1","safeReason":"approved"}
                                """))
                .andExpect(status().isForbidden());

        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(post("/api/v1/agent-approvals/7001/approve")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"decisionEventId":"decision-event-1","safeReason":"approved"}
                                """))
                .andExpect(status().isForbidden());

        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.allowed());
        mockMvc.perform(post("/api/v1/agent-approvals/7001/approve")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:approval:decide"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"decisionEventId":"decision-event-1","safeReason":"approved","actorId":"999"}
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(queryService, approvalService);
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

    private static AgentGovernanceViews.ApprovalDetail approvalDetail(AgentApprovalStatus status) {
        return new AgentGovernanceViews.ApprovalDetail(
                approvalSummary(status),
                List.of(new AgentGovernanceViews.ApprovalDecisionView(
                        8001L,
                        7001L,
                        "decision-event-1",
                        1,
                        AgentApprovalDecisionValue.APPROVE,
                        PrincipalType.SYS_USER,
                        601L,
                        "approved by ops",
                        NOW.minusSeconds(10)
                ))
        );
    }

    private static AgentGovernanceViews.ApprovalSummary approvalSummary(AgentApprovalStatus status) {
        return new AgentGovernanceViews.ApprovalSummary(
                7001L,
                6001L,
                4001L,
                5001L,
                3001L,
                AgentApprovalMode.SINGLE,
                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                "safe-digest",
                status,
                1,
                status == AgentApprovalStatus.APPROVED ? 1 : 0,
                NOW.plusSeconds(600),
                NOW.minusSeconds(30),
                null,
                null,
                2L
        );
    }

    private static SecurityContext agentContext(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(11L, "admin-11", "ADMIN", "Admin 11", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                permissions,
                List.of(new SecurityDataScope("agent:approval", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-approval-web",
                AuthenticationMethod.BEARER
        );
    }
}
