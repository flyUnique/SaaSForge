package io.saasforge.app.agent.web;

import io.saasforge.agent.application.policy.AgentPolicyManagementService;
import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentPolicyCodes;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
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

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AgentPolicyController.class,
        properties = {
                "saasforge.auth.token-secret=agent-policy-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AgentPolicyWebMvcTest extends AbstractWebMvcSliceTest {

    private static final Instant NOW = Instant.parse("2026-08-27T17:00:00Z");

    @MockitoBean
    private AgentPolicyManagementService service;

    @Test
    void listsPoliciesAndReadsPlatformProjectionWithStringIds() throws Exception {
        when(service.find(any(), any())).thenReturn(new AgentGovernanceViews.PolicyPage(List.of(policyView()), null));
        when(service.platformPolicy(any())).thenReturn(platformPolicyView());

        mockMvc.perform(get("/api/v1/agent-policies")
                        .param("scope", "TENANT")
                        .param("afterPolicyId", "8000")
                        .param("limit", "20")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:policy:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].policyId").value("9001"))
                .andExpect(jsonPath("$.data.items[0].policyCode").value(AgentPolicyCodes.RUNTIME))
                .andExpect(jsonPath("$.data.items[0].targetScope").value("TENANT"));

        mockMvc.perform(get("/api/v1/agent-policies/platform")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:policy:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.platform").value(true))
                .andExpect(jsonPath("$.data.policyId").doesNotExist())
                .andExpect(jsonPath("$.data.content.maxToolCalls").value("16"));

        ArgumentCaptor<AgentGovernanceQueries.Policies> queryCaptor =
                ArgumentCaptor.forClass(AgentGovernanceQueries.Policies.class);
        verify(service).find(any(), queryCaptor.capture());
        assertThat(queryCaptor.getValue().scopeFilters()).containsExactly(AgentPolicyScope.TENANT);
        assertThat(queryCaptor.getValue().afterPolicyIdExclusive()).isEqualTo(8000L);
        assertAuthorization("agent:policy:read", "agent:policy");
    }

    @Test
    void putsTenantPolicyWithServerOwnedPolicyCodeAndVersionCas() throws Exception {
        when(service.put(any(), any())).thenReturn(policyView());

        mockMvc.perform(put("/api/v1/agent-policies/TENANT")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:policy:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "executionEnabled": true,
                                  "maxModelTurns": 6,
                                  "maxToolCalls": 8,
                                  "maxWriteActions": 2,
                                  "maxWallClockMillis": "300000",
                                  "maxInputTokens": "64000",
                                  "maxOutputTokens": "8000",
                                  "maxOutputBytes": "524288",
                                  "minimumRiskLevel": "BUSINESS_MUTATION",
                                  "minimumApprovalMode": "DUAL",
                                  "expectedVersion": "5"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.policyId").value("9001"))
                .andExpect(jsonPath("$.data.policyCode").value(AgentPolicyCodes.RUNTIME));

        ArgumentCaptor<AgentGovernanceQueries.PutPolicy> commandCaptor =
                ArgumentCaptor.forClass(AgentGovernanceQueries.PutPolicy.class);
        verify(service).put(any(), commandCaptor.capture());
        assertThat(commandCaptor.getValue().scope()).isEqualTo(AgentPolicyScope.TENANT);
        assertThat(commandCaptor.getValue().scopeRefId()).isNull();
        assertThat(commandCaptor.getValue().expectedVersion()).isEqualTo(5L);
        assertThat(commandCaptor.getValue().content().minimumApprovalMode()).isEqualTo(AgentApprovalMode.DUAL);
        assertAuthorization("agent:policy:manage", "agent:policy");
    }

    @Test
    void requiresScopeRefOnlyForReferenceScopesAndRejectsPlatformMutation() throws Exception {
        mockMvc.perform(put("/api/v1/agent-policies/TENANT/9001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:policy:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPolicyBody("0")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/v1/agent-policies/CAPABILITY")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:policy:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPolicyBody("0")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/v1/agent-policies/platform")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:policy:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPolicyBody("0")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void rejectsUnknownPolicyCodeFieldApiKeyAndMissingPermissionBeforeServiceCall() throws Exception {
        mockMvc.perform(put("/api/v1/agent-policies/TENANT")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:policy:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "policyCode": "other",
                                  "executionEnabled": true,
                                  "maxModelTurns": 6,
                                  "maxToolCalls": 8,
                                  "maxWriteActions": 2,
                                  "maxWallClockMillis": "300000",
                                  "maxInputTokens": "64000",
                                  "maxOutputTokens": "8000",
                                  "maxOutputBytes": "524288",
                                  "minimumRiskLevel": "BUSINESS_MUTATION",
                                  "minimumApprovalMode": "DUAL",
                                  "expectedVersion": "0"
                                }
                                """))
                .andExpect(status().isBadRequest());

        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/agent-policies")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey test-api-key"))
                .andExpect(status().isForbidden());

        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get("/api/v1/agent-policies")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of()))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(service);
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

    private static String validPolicyBody(String expectedVersion) {
        return """
                {
                  "executionEnabled": true,
                  "maxModelTurns": 6,
                  "maxToolCalls": 8,
                  "maxWriteActions": 2,
                  "maxWallClockMillis": "300000",
                  "maxInputTokens": "64000",
                  "maxOutputTokens": "8000",
                  "maxOutputBytes": "524288",
                  "minimumRiskLevel": "BUSINESS_MUTATION",
                  "minimumApprovalMode": "DUAL",
                  "expectedVersion": "%s"
                }
                """.formatted(expectedVersion);
    }

    private static AgentGovernanceViews.PolicyView policyView() {
        return new AgentGovernanceViews.PolicyView(
                9001L,
                false,
                AgentPolicyScope.TENANT,
                null,
                AgentPolicyCodes.RUNTIME,
                2,
                AgentPolicyStatus.ACTIVE,
                content(),
                501L,
                NOW.minusSeconds(120),
                501L,
                NOW.minusSeconds(120),
                null,
                null,
                5L
        );
    }

    private static AgentGovernanceViews.PolicyView platformPolicyView() {
        return new AgentGovernanceViews.PolicyView(
                null,
                true,
                null,
                null,
                AgentPolicyCodes.RUNTIME,
                1,
                AgentPolicyStatus.ACTIVE,
                new AgentPolicyContent(
                        true,
                        8,
                        16,
                        3,
                        Duration.ofMinutes(10).toMillis(),
                        128_000L,
                        16_000L,
                        1_048_576L,
                        AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE
                ),
                null,
                null,
                null,
                null,
                null,
                null,
                0L
        );
    }

    private static AgentPolicyContent content() {
        return new AgentPolicyContent(
                true,
                6,
                8,
                2,
                Duration.ofMinutes(5).toMillis(),
                64_000L,
                8_000L,
                524_288L,
                AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                AgentApprovalMode.DUAL
        );
    }

    private static SecurityContext agentContext(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(11L, "admin-11", "ADMIN", "Admin 11", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                permissions,
                List.of(new SecurityDataScope("agent:policy", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-policy-web",
                AuthenticationMethod.BEARER
        );
    }
}
