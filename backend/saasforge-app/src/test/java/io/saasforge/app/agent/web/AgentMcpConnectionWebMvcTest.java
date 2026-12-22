package io.saasforge.app.agent.web;


import io.saasforge.agent.application.mcp.AgentMcpCommands;
import io.saasforge.agent.application.mcp.AgentMcpConnectionService;
import io.saasforge.agent.application.mcp.AgentMcpViews;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AgentMcpConnectionController.class,
        properties = {
                "saasforge.auth.token-secret=agent-mcp-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AgentMcpConnectionWebMvcTest extends AbstractWebMvcSliceTest {

    private static final Instant NOW = Instant.parse("2026-08-28T01:45:00Z");

    @MockitoBean
    private AgentMcpConnectionService connectionService;

    @MockitoBean
    private io.saasforge.agent.application.mcp.AgentMcpDiscoveryService discoveryService;

    @MockitoBean
    private io.saasforge.agent.application.mcp.AgentMcpToolPublicationService publicationService;

    @Test
    void refusesDirectoryStateInConfigurationEdits() throws Exception {
        mockMvc.perform(put("/api/v1/agent-mcp-connections/1001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Registry","transport":"STREAMABLE_HTTP","status":"DISABLED",
                                 "endpointUri":"https://mcp.example.com/mcp","expectedVersionNo":"1"}
                                """))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(connectionService);
    }

    @Test
    void rejectsUnknownTransportOnCreateAndDisabledUpdateBeforeCallingTheService() throws Exception {
        for (String transport : List.of("HTTP_SSE", "UNKNOWN")) {
            mockMvc.perform(post("/api/v1/agent-mcp-connections")
                            .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:manage"))))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"code":"registry","name":"Registry","transport":"%s",
                                     "endpointUri":"https://mcp.example.com/mcp","credentialBindings":[],"egressPolicy":{}}
                                    """.formatted(transport)))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(put("/api/v1/agent-mcp-connections/1001")
                            .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:manage"))))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"name":"Registry","transport":"%s",
                                     "endpointUri":"https://mcp.example.com/mcp","expectedVersionNo":"0"}
                                    """.formatted(transport)))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(connectionService);
    }

    @Test
    void performsServerOwnedDiscoveryAndReturnsToolsAndConnectionVersion() throws Exception {
        var json = new tools.jackson.databind.json.JsonMapper();
        var snapshot = io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot.succeeded(2001L, io.saasforge.metadata.MetadataOwner.tenant(22L, 11L), 1001L, 1, json.readTree("[{\"name\":\"lookup\",\"inputSchema\":{\"type\":\"object\"}}]"), json.createArrayNode(), json.createArrayNode(), tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode(), PrincipalType.SYS_USER, 501L, NOW, 2L);
        when(discoveryService.discover(any(), eq(1001L))).thenReturn(snapshot);
        mockMvc.perform(post("/api/v1/agent-mcp-connections/1001/discover")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:discover")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.snapshotId").value("2001"))
                .andExpect(jsonPath("$.data.connectionVersionNo").value("2"))
                .andExpect(jsonPath("$.data.toolsPayload[0].name").value("lookup"));
        assertAuthorization("agent:mcp:discover", "agent:mcp");
    }

    @Test
    void stagingRequiresIndependentPermissionAndExplicitGovernanceWithoutClientSchemas() throws Exception {
        var version = org.mockito.Mockito.mock(io.saasforge.agent.core.capability.AgentCapabilityVersion.class);
        when(version.id()).thenReturn(7001L);
        when(version.capabilityId()).thenReturn(6001L);
        when(version.ref()).thenReturn(io.saasforge.agent.core.capability.AgentCapabilityRef.of("registry.lookup", 1));
        when(version.status()).thenReturn(io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.STAGED);
        when(version.contentHash()).thenReturn("b".repeat(64));
        when(publicationService.stage(any(), any())).thenReturn(version);
        String body = """
                {"snapshotId":"2001","toolName":"lookup","capabilityCode":"registry.lookup",
                 "capabilityName":"Registry lookup","capabilityVersion":1,"requiredPermissions":["registry:lookup"],
                 "riskLevel":"READ_ONLY","minimumApprovalMode":"NONE","idempotencyMode":"IDEMPOTENT",
                 "dataClassification":"INTERNAL","timeoutMillis":"3000","maxInputBytes":"4096","maxOutputBytes":"8192"}
                """;
        mockMvc.perform(post("/api/v1/agent-mcp-connections/1001/stage-tool")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:publish"))))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.capabilityVersionId").value("7001"))
                .andExpect(jsonPath("$.data.status").value("STAGED"));
        assertAuthorization("agent:mcp:publish", "agent:mcp");
        var captor = ArgumentCaptor.forClass(io.saasforge.agent.application.mcp.AgentMcpStageToolCommand.class);
        verify(publicationService).stage(any(), captor.capture());
        assertThat(captor.getValue().snapshotId()).isEqualTo(2001L);
        assertThat(captor.getValue().requiredPermissions()).containsExactly("registry:lookup");
        var forged = new tools.jackson.databind.json.JsonMapper().readTree(body);
        ((tools.jackson.databind.node.ObjectNode) forged).putObject("inputSchema");
        mockMvc.perform(post("/api/v1/agent-mcp-connections/1001/stage-tool")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:publish"))))
                        .contentType(MediaType.APPLICATION_JSON).content(forged.toString()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listsAndGetsConnectionsWithReadPermissionWithoutSecretValues() throws Exception {
        when(connectionService.list(any(), eq(20), eq(0L)))
                .thenReturn(new AgentMcpViews.ConnectionPage(List.of(connectionView()), null));
        when(connectionService.get(any(), eq(1001L))).thenReturn(connectionView());

        mockMvc.perform(get("/api/v1/agent-mcp-connections")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].connectionId").value("1001"))
                .andExpect(jsonPath("$.data.items[0].connectionCode").value("hk-registry"))
                .andExpect(jsonPath("$.data.items[0].credentialBindings[0].header").value("api-token"))
                .andExpect(jsonPath("$.data.items[0].credentialBindings[0].credentialId").doesNotExist())
                .andExpect(content().string(not(containsString("secret://tenant/hk-registry"))));
        assertAuthorization("agent:mcp:read", "agent:mcp");

        mockMvc.perform(get("/api/v1/agent-mcp-connections/1001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.connectionId").value("1001"))
                .andExpect(content().string(not(containsString("vault://"))));
        assertAuthorization("agent:mcp:read", "agent:mcp");
    }

    @Test
    void rejectsLegacyReferencesDuplicateHeadersAndInvalidCredentialSelectionWithoutEchoingInput() throws Exception {
        for (String selection : List.of(
                "\"secretRefs\":{\"Authorization\":\"secret://old-reference\"}",
                "\"credentialBindings\":[{\"header\":\"Authorization\",\"scheme\":\"API_KEY\",\"credentialId\":\"1\"},"
                        + "{\"header\":\"authorization\",\"scheme\":\"BEARER\",\"credentialId\":\"2\"}]",
                "\"credentialBindings\":[{\"header\":\"Authorization\",\"scheme\":\"invalid-controlled-value\",\"credentialId\":\"1\"}]")) {
            mockMvc.perform(post("/api/v1/agent-mcp-connections")
                            .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:manage"))))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"code":"registry","name":"Registry","transport":"STREAMABLE_HTTP",
                                     "endpointUri":"https://mcp.example.com/mcp","egressPolicy":{},%s}
                                    """.formatted(selection)))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().string(not(containsString("old-reference"))))
                    .andExpect(content().string(not(containsString("invalid-controlled-value"))));
        }
        verifyNoInteractions(connectionService);
    }

    @Test
    void createsAndUpdatesConnectionsWithStrictSafeRequests() throws Exception {
        mockMvc.perform(post("/api/v1/agent-mcp-connections")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "hk-registry",
                                  "name": "HK Registry",
                                  "transport": "STREAMABLE_HTTP",
                                  "endpointUri": "https://mcp.example.com/mcp",
                                  "credentialBindings": [{"header":"Api-Token","scheme":"API_KEY","credentialId":"98201"}],
                                  "egressPolicy": {},
                                  "tenantId": "999"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(connectionService);

        when(connectionService.create(any(), any())).thenReturn(connectionView());
        mockMvc.perform(post("/api/v1/agent-mcp-connections")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "hk-registry",
                                  "name": "HK Registry",
                                  "description": "Company registry MCP",
                                  "transport": "STREAMABLE_HTTP",
                                  "endpointUri": "https://mcp.example.com/mcp",
                                  "credentialBindings": [{"header":"Api-Token","scheme":"API_KEY","credentialId":"98201"}],
                                  "egressPolicy": {}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.connectionId").value("1001"))
                .andExpect(content().string(not(containsString("secret://tenant/hk-registry"))));

        ArgumentCaptor<AgentMcpCommands.CreateConnection> createCaptor =
                ArgumentCaptor.forClass(AgentMcpCommands.CreateConnection.class);
        verify(connectionService).create(any(), createCaptor.capture());
        assertThat(createCaptor.getValue().code()).isEqualTo("hk-registry");
        assertThat(createCaptor.getValue().credentialBindings()).containsExactly(
                new AgentMcpAuthentication.Selection("api-token", AgentMcpAuthentication.Scheme.API_KEY, 98201L));
        assertAuthorization("agent:mcp:manage", "agent:mcp");

        when(connectionService.update(any(), any())).thenReturn(connectionView());
        mockMvc.perform(put("/api/v1/agent-mcp-connections/1001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:mcp:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "HK Registry",
                                  "description": "Company registry MCP",
                                  "transport": "STREAMABLE_HTTP",
                                  "endpointUri": "https://mcp.example.com/mcp",
                                  "credentialBindings": [{"header":"Api-Token","scheme":"API_KEY","credentialId":"98201"}],
                                  "egressPolicy": {},
                                  "expectedVersionNo": "2"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionNo").value("2"));

        ArgumentCaptor<AgentMcpCommands.UpdateConnection> updateCaptor =
                ArgumentCaptor.forClass(AgentMcpCommands.UpdateConnection.class);
        verify(connectionService).update(any(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().connectionId()).isEqualTo(1001L);
        assertThat(updateCaptor.getValue().expectedVersionNo()).isEqualTo(2L);
        assertAuthorization("agent:mcp:manage", "agent:mcp");
    }

    @Test
    void onlyServerDiscoveryIsExposed() {
        var routes = java.util.Arrays.stream(AgentMcpConnectionController.class.getDeclaredMethods())
                .map(method -> method.getAnnotation(org.springframework.web.bind.annotation.PostMapping.class))
                .filter(java.util.Objects::nonNull)
                .flatMap(mapping -> java.util.Arrays.stream(mapping.value())).toList();
        org.assertj.core.api.Assertions.assertThat(routes).contains("/{connectionId}/discover")
                .doesNotContain("/{connectionId}/discovery-success", "/{connectionId}/discovery-failure");
    }

    @Test
    void rejectsCustomerApiKeyAndMissingPermissionBeforeMcpServiceCall() throws Exception {
        mockMvc.perform(get("/api/v1/agent-mcp-connections")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customerContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));

        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/agent-mcp-connections")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey test-api-key"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get("/api/v1/agent-mcp-connections")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(connectionService);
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
                List.of(new SecurityDataScope("agent:mcp", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-mcp-web",
                AuthenticationMethod.BEARER
        );
    }

    private static AgentMcpViews.ConnectionView connectionView() {
        return new AgentMcpViews.ConnectionView(
                1001L,
                22L,
                11L,
                "hk-registry",
                "HK Registry",
                "Company registry MCP",
                AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.com/mcp",
                List.of(new AgentMcpAuthentication.View("api-token", AgentMcpAuthentication.Scheme.API_KEY, null)),
                AgentMcpConnectionStatus.ACTIVE,
                PrincipalType.SYS_USER,
                501L,
                NOW,
                PrincipalType.SYS_USER,
                501L,
                NOW,
                2L, new tools.jackson.databind.json.JsonMapper().createObjectNode(), null, false, null
        );
    }

    private static AgentMcpViews.DiscoverySnapshotView snapshotView() {
        return new AgentMcpViews.DiscoverySnapshotView(
                2001L,
                22L,
                11L,
                1001L,
                3,
                AgentMcpDiscoveryStatus.SUCCEEDED,
                "a".repeat(64),
                null,
                null,
                PrincipalType.SYS_USER,
                501L,
                NOW, null, new tools.jackson.databind.json.JsonMapper().createArrayNode(), new tools.jackson.databind.json.JsonMapper().createArrayNode(), new tools.jackson.databind.json.JsonMapper().createArrayNode()
        );
    }
}
