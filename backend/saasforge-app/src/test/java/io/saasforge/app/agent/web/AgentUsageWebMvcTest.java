package io.saasforge.app.agent.web;

import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.agent.application.query.AgentUsageQueryService;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AgentUsageController.class,
        properties = {
                "saasforge.auth.token-secret=agent-usage-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AgentUsageWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private AgentUsageQueryService service;

    @Test
    void summarizesUsageWithStringIdsAndNoPayloadFields() throws Exception {
        when(service.summarize(any(), any())).thenReturn(new AgentGovernanceViews.UsageSummary(List.of(
                new AgentGovernanceViews.UsageRow(
                        1001L,
                        AgentCapabilityRef.of("platform.todo.create", 1),
                        "tool.output.bytes",
                        AgentBudgetUnit.OUTPUT_BYTE,
                        BigDecimal.valueOf(2048),
                        2
                )
        )));

        mockMvc.perform(get("/api/v1/agent-usage")
                        .param("occurredFromInclusive", "2026-08-27T00:00:00Z")
                        .param("occurredToExclusive", "2026-08-28T00:00:00Z")
                        .param("definitionId", "1001")
                        .param("capabilityCode", "platform.todo.create")
                        .param("capabilityVersion", "1")
                        .param("limit", "50")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:usage:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].definitionId").value("1001"))
                .andExpect(jsonPath("$.data.rows[0].capability.code").value("platform.todo.create"))
                .andExpect(jsonPath("$.data.rows[0].totalAmount").value(2048))
                .andExpect(content().string(not(containsString("prompt"))))
                .andExpect(content().string(not(containsString("toolArguments"))));

        ArgumentCaptor<AgentGovernanceQueries.Usage> queryCaptor =
                ArgumentCaptor.forClass(AgentGovernanceQueries.Usage.class);
        verify(service).summarize(any(), queryCaptor.capture());
        assertThat(queryCaptor.getValue().occurredFromInclusive()).isEqualTo(Instant.parse("2026-08-27T00:00:00Z"));
        assertThat(queryCaptor.getValue().definitionId()).isEqualTo(1001L);
        assertThat(queryCaptor.getValue().capabilityCode()).isEqualTo("platform.todo.create");
        assertAuthorization("agent:usage:read", "agent:usage");
    }

    @Test
    void rejectsMalformedDecimalApiKeyAndMissingPermissionBeforeServiceCall() throws Exception {
        mockMvc.perform(get("/api/v1/agent-usage")
                        .param("definitionId", "not-a-decimal")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:usage:read")))))
                .andExpect(status().isBadRequest());

        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/agent-usage")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey test-api-key"))
                .andExpect(status().isForbidden());

        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get("/api/v1/agent-usage")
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

    private static SecurityContext agentContext(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(11L, "admin-11", "ADMIN", "Admin 11", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                permissions,
                List.of(new SecurityDataScope("agent:usage", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-usage-web",
                AuthenticationMethod.BEARER
        );
    }
}
