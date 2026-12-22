package io.saasforge.app.agent.web;

import io.saasforge.agent.application.catalog.AgentCapabilityCatalogQueryService;
import io.saasforge.agent.application.catalog.AgentModelProfileCatalogQueryService;
import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.thread.AgentDataClassification;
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
        controllers = {
                AgentDefinitionController.class,
                AgentCapabilityController.class,
                AgentModelProfileController.class
        },
        properties = {
                "saasforge.auth.token-secret=agent-definition-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AgentDefinitionWebMvcTest extends AbstractWebMvcSliceTest {

    @Test
    void capabilityCatalogRejectsUnsupportedGlobalSelector() throws Exception {
        mockMvc.perform(get("/api/v1/agent-capabilities")
                        .param("metadataScope", "GLOBAL")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:capability:read")))))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(capabilityCatalogQueryService);
    }

    private static final Instant NOW = Instant.parse("2026-08-27T06:30:00Z");

    @MockitoBean
    private AgentDefinitionService definitionService;

    @MockitoBean
    private AgentCapabilityCatalogQueryService capabilityCatalogQueryService;

    @MockitoBean
    private AgentModelProfileCatalogQueryService modelProfileCatalogQueryService;

    @Test
    void listsDefinitionsWithStringIdsTrustedContextAndReadPermission() throws Exception {
        when(definitionService.list(any(), eq(20), eq(0L)))
                .thenReturn(new AgentDefinitionViews.DefinitionPage(List.of(definitionSummary()), null));

        mockMvc.perform(get("/api/v1/agents")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:definition:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].definitionId").value("1001"))
                .andExpect(jsonPath("$.data.items[0].metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("3"))
                .andExpect(jsonPath("$.data.items[0].studioAvailable").value(true))
                .andExpect(jsonPath("$.data.items[0].previewAvailable").value(false))
                .andExpect(jsonPath("$.data.nextDefinitionId").doesNotExist());

        ArgumentCaptor<io.saasforge.security.SecurityContext> contextCaptor =
                ArgumentCaptor.forClass(io.saasforge.security.SecurityContext.class);
        verify(definitionService).list(contextCaptor.capture(), eq(20), eq(0L));
        assertThat(contextCaptor.getValue().appId()).isEqualTo(22L);
        assertThat(contextCaptor.getValue().tenantId()).isEqualTo(11L);
        assertAuthorization("agent:definition:read", "agent:definition");
    }

    @Test
    void rejectsNonAdminTenantEvenWhenAgentPermissionIsGranted() throws Exception {
        when(definitionService.list(any(), eq(20), eq(0L)))
                .thenReturn(new AgentDefinitionViews.DefinitionPage(List.of(definitionSummary()), null));

        mockMvc.perform(get("/api/v1/agents")
                        .header(HttpHeaders.AUTHORIZATION, bearer(nonAdminAgentContext(
                                Set.of("agent:definition:read")
                        ))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AGENT_ADMIN_TENANT_REQUIRED"));

        verifyNoInteractions(authorizationPort, definitionService);
    }

    @Test
    void createDefinitionRejectsClientScopeIdsBeforeServiceCall() throws Exception {
        mockMvc.perform(post("/api/v1/agents")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "metadataScope": "TENANT",
                                  "code": "support",
                                  "name": "Support Agent",
                                  "appId": "999"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(definitionService);
        assertAuthorization("agent:definition:manage", "agent:definition");
    }

    @Test
    void definitionDetailUsesCurrentMetadataScopeForItsReleases() throws Exception {
        when(definitionService.get(any(), eq(1001L))).thenReturn(new AgentDefinitionViews.DefinitionDetail(
                definitionSummary(), List.of(releaseDetail()), List.of(aliasView())));

        mockMvc.perform(get("/api/v1/agents/1001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:definition:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.definition.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.definition.scope").doesNotExist())
                .andExpect(jsonPath("$.data.releases[0].metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.releases[0].scope").doesNotExist())
                .andExpect(jsonPath("$.data.releases[0].releaseId").value("2001"));

        assertAuthorization("agent:definition:read", "agent:definition");
    }

    @Test
    void createReleaseRejectsUnknownPlannerAuthorityFieldsAndDoesNotEchoSystemInstruction() throws Exception {
        mockMvc.perform(post("/api/v1/agents/1001/releases")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validCreateReleaseRequest("""
                                  "executionMode": "MANUAL",
                                """)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(definitionService);

        when(definitionService.createRelease(any(), any())).thenReturn(releaseDetail());
        mockMvc.perform(post("/api/v1/agents/1001/releases")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validCreateReleaseRequest("")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.releaseId").value("2001"))
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist())
                .andExpect(jsonPath("$.data.content.systemInstructionPresent").value(true))
                .andExpect(jsonPath("$.data.content.systemInstructionDigest").value("d".repeat(64)))
                .andExpect(jsonPath("$.data.skillBindings[0].skillReleaseId").value("5001"))
                .andExpect(jsonPath("$.data.skillBindings[0].skillCode").value("document-basics"))
                .andExpect(jsonPath("$.data.skillBindings[0].releaseNo").value(1))
                .andExpect(jsonPath("$.data.skillBindings[0].contentHash").value("e".repeat(64)))
                .andExpect(content().string(not(containsString("Use private instruction"))));

        ArgumentCaptor<AgentDefinitionCommands.CreateRelease> commandCaptor =
                ArgumentCaptor.forClass(AgentDefinitionCommands.CreateRelease.class);
        verify(definitionService).createRelease(any(), commandCaptor.capture());
        assertThat(commandCaptor.getValue().definitionId()).isEqualTo(1001L);
        assertThat(commandCaptor.getValue().scope()).isEqualTo(io.saasforge.metadata.MetadataScope.TENANT);
        assertThat(commandCaptor.getValue().capabilityRefs())
                .containsExactly(io.saasforge.agent.core.capability.AgentCapabilityRef.of("platform.todo.list-own-open", 1));
        assertThat(commandCaptor.getValue().skillRefs())
                .containsExactly(new AgentSkillRef("document-basics", 1));
        assertAuthorization("agent:definition:manage", "agent:definition");
    }

    @Test
    void publishAndAliasUseDedicatedPermissionsAndStringVersions() throws Exception {
        when(definitionService.publish(any(), any())).thenReturn(releaseDetail());
        when(definitionService.putAlias(any(), any())).thenReturn(aliasView());

        mockMvc.perform(post("/api/v1/agents/1001/releases/2001/publish")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:definition:publish"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"metadataScope":"TENANT","expectedVersionNo":"0"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.releaseId").value("2001"))
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist())
                .andExpect(jsonPath("$.data.versionNo").value("1"));
        assertAuthorization("agent:definition:publish", "agent:definition");

        mockMvc.perform(put("/api/v1/agents/1001/aliases/prod")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"metadataScope":"TENANT","releaseId":"2001","expectedVersionNo":"0"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aliasId").value("3001"))
                .andExpect(jsonPath("$.data.versionNo").value("1"));
        assertAuthorization("agent:definition:manage", "agent:definition");
    }

    @Test
    void capabilityAndModelCatalogsRequireReadPermissionAndExposeOnlySafeFields() throws Exception {
        when(capabilityCatalogQueryService.listAvailable(any(), eq(io.saasforge.metadata.MetadataScope.TENANT), eq(20), eq(0L)))
                .thenReturn(new AgentDefinitionViews.CapabilityPage(List.of(capabilityView()), null));
        when(modelProfileCatalogQueryService.listAvailable(any(), eq("")))
                .thenReturn(List.of(new AgentDefinitionViews.ModelProfileView("planner-safe", 128_000, 16_000)));

        mockMvc.perform(get("/api/v1/agent-capabilities")
                        .param("metadataScope", "TENANT")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:capability:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].capabilityVersionId").value("4001"))
                .andExpect(jsonPath("$.data.items[0].capabilityCode").value("platform.todo.list-own-open"))
                .andExpect(jsonPath("$.data.items[0].executionTarget").value("LOCAL_TRUSTED"))
                .andExpect(content().string(not(containsString("Executor"))));
        assertAuthorization("agent:capability:read", "agent:capability");

        mockMvc.perform(get("/api/v1/agent-model-profiles")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:capability:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].code").value("planner-safe"))
                .andExpect(jsonPath("$.data.items[0].maxInputTokens").value(128_000))
                .andExpect(jsonPath("$.data.items[0].maxOutputTokens").value(16_000))
                .andExpect(content().string(not(containsString("provider"))))
                .andExpect(content().string(not(containsString("modelName"))));
        assertAuthorization("agent:capability:read", "agent:capability");
    }

    @Test
    void rejectsAnonymousCustomerBearerApiKeyAndMissingPermissionBeforeRuntimeCall() throws Exception {
        mockMvc.perform(get("/api/v1/agents"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/agents")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customerContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));

        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/agents")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey test-api-key"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get("/api/v1/agents")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(definitionService, capabilityCatalogQueryService, modelProfileCatalogQueryService);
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
                List.of(new SecurityDataScope("agent:definition", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-web",
                AuthenticationMethod.BEARER
        );
    }

    private static SecurityContext nonAdminAgentContext(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(12L, "tenant-12", "ORGANIZATION", "Tenant 12", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                permissions,
                List.of(new SecurityDataScope("agent:definition", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-web-non-admin",
                AuthenticationMethod.BEARER
        );
    }

    private static String validCreateReleaseRequest(String extraTopLevelFields) {
        return """
                {
                %s
                  "metadataScope": "TENANT",
                  "systemInstruction": "Use private instruction",
                  "modelProfileCode": "planner-safe",
                  "inputMessageClassification": "CONFIDENTIAL",
                  "outputMessageClassification": "INTERNAL",
                  "outputSchema": {"type": "object"},
                  "retentionPolicy": {
                    "messageContent": "P7D",
                    "toolArguments": "P7D",
                    "toolResult": "P7D",
                    "approvalFrozenArguments": "P7D"
                  },
                  "timingPolicy": {"approvalTtl": "PT5M"},
                  "capabilityRefs": [
                    {"capabilityCode": "platform.todo.list-own-open", "capabilityVersion": 1}
                  ],
                  "skillRefs": [
                    {"skillCode": "document-basics", "releaseNo": 1}
                  ],
                  "audiences": ["agent-runtime"],
                  "allowedPrincipalTypes": ["SYS_USER"],
                  "allowedAuthenticationMethods": ["BEARER"],
                  "maxModelTurns": 4,
                  "maxToolCalls": 8,
                  "maxWriteActions": 1,
                  "maxWallClockMillis": "300000",
                  "maxInputTokens": "16000",
                  "maxOutputTokens": "2000",
                  "maxOutputBytes": "65536",
                  "minimumRiskLevel": "READ_ONLY",
                  "minimumApprovalMode": "NONE",
                  "idempotencyKey": "release-key-1"
                }
                """.formatted(extraTopLevelFields);
    }

    private static AgentDefinitionViews.DefinitionSummary definitionSummary() {
        return new AgentDefinitionViews.DefinitionSummary(
                1001L,
                "TENANT",
                "support",
                "Support Agent",
                "Tenant support",
                AgentDefinitionStatus.ACTIVE,
                2,
                3L,
                NOW,
                NOW
        );
    }

    private static AgentDefinitionViews.ReleaseDetail releaseDetail() {
        return new AgentDefinitionViews.ReleaseDetail(
                2001L,
                1001L,
                "TENANT",
                1,
                AgentReleaseStatus.ACTIVE,
                new AgentDefinitionViews.ReleaseContentView(
                        "planner-safe",
                        Set.of("MULTI_MESSAGE", "STRUCTURED_OUTPUT"),
                        AgentDataClassification.CONFIDENTIAL,
                        AgentDataClassification.INTERNAL,
                        "c".repeat(64),
                        new AgentDefinitionViews.RetentionPolicyView("P7D", "P7D", "P7D", "P7D"),
                        new AgentDefinitionViews.TimingPolicyView("PT5M"),
                        Set.of("agent-runtime"),
                        Set.of(PrincipalType.SYS_USER),
                        Set.of(AuthenticationMethod.BEARER),
                        4,
                        8,
                        1,
                        300_000L,
                        16_000L,
                        2_000L,
                        65_536L,
                        AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE,
                        true,
                        23,
                        "d".repeat(64)
                ),
                List.of(new AgentDefinitionViews.CapabilityBindingView(
                        4001L,
                        "platform.todo.list-own-open",
                        1,
                        AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE
                )),
                List.of(new AgentDefinitionViews.SkillBindingView(
                        5001L,
                        "document-basics",
                        1,
                        "e".repeat(64)
                )),
                "release-key-1",
                "e".repeat(64),
                "f".repeat(64),
                501L,
                NOW,
                501L,
                NOW,
                null,
                null,
                1L
        );
    }

    private static AgentDefinitionViews.AliasView aliasView() {
        return new AgentDefinitionViews.AliasView(
                3001L,
                1001L,
                "prod",
                2001L,
                AgentAliasStatus.ACTIVE,
                501L,
                NOW,
                null,
                null,
                1L
        );
    }

    private static AgentDefinitionViews.CapabilityView capabilityView() {
        return new AgentDefinitionViews.CapabilityView(
                4001L,
                "APP",
                "platform.todo.list-own-open",
                1,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                AgentDataClassification.INTERNAL,
                Set.of("todo:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("agent-runtime"),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                30_000L,
                4096L,
                4096L,
                "a".repeat(64),
                NOW
        );
    }
}
