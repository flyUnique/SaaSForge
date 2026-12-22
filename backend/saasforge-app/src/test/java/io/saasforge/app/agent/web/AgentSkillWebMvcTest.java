package io.saasforge.app.agent.web;


import io.saasforge.agent.application.skill.AgentSkillCommands;
import io.saasforge.agent.application.skill.AgentSkillContentQueryService;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.application.skill.AgentSkillViews;
import io.saasforge.agent.core.skill.AgentSkillAction;
import io.saasforge.agent.core.skill.AgentSkillDefinitionStatus;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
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
        controllers = {AgentSkillController.class, AgentSkillContentController.class},
        properties = {
                "saasforge.auth.token-secret=agent-skill-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AgentSkillWebMvcTest extends AbstractWebMvcSliceTest {

    private static final Instant NOW = Instant.parse("2026-08-28T01:30:00Z");

    @MockitoBean
    private AgentSkillService skillService;

    @MockitoBean
    private AgentSkillContentQueryService contentService;

    @Test
    void rejectsMissingReasonOrRequestKeyAndClientSuppliedActorBeforeAnyWrite() throws Exception {
        for (String body : List.of(
                """
                {"metadataScope":"TENANT","expectedVersionNo":"1"}
                """,
                """
                {"metadataScope":"TENANT","expectedVersionNo":"1","reason":"   ","idempotencyKey":"key"}
                """,
                """
                {"metadataScope":"TENANT","expectedVersionNo":"1","reason":"invalid key","idempotencyKey":"path/part"}
                """,
                """
                {"metadataScope":"TENANT","expectedVersionNo":"1","reason":"invalid","idempotencyKey":"k","force":true}
                """,
                """
                {"metadataScope":"TENANT","expectedVersionNo":1,"reason":"invalid","idempotencyKey":"k"}
                """,
                """
                {"metadataScope":"TENANT","expectedVersionNo":"1","reason":"too much","idempotencyKey":"k","actorId":"123"}
                """)) {
            mockMvc.perform(post("/api/v1/agent-skills/1001/releases/2001/retire")
                            .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:publish"))))
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(skillService);
    }

    @Test
    void readsExactSkillContentWithNoStoreAndStringIds() throws Exception {
        var json = new tools.jackson.databind.json.JsonMapper();
        when(contentService.get(any(), eq(1001L), eq(9007199254740993L))).thenReturn(
                new AgentSkillViews.ContentPreview(1001L, 9007199254740993L, 2, "a".repeat(64),
                        new AgentSkillViews.ContentView("Published guide", json.createArrayNode(), json.createObjectNode())));
        mockMvc.perform(get("/api/v1/agent-skills/1001/releases/9007199254740993/content")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:read")))))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.releaseId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.releaseNo").value(2))
                .andExpect(jsonPath("$.data.body").value("Published guide"));
        assertAuthorization("agent:skill:read", "agent:skill");
        ArgumentCaptor<SecurityContext> trusted = ArgumentCaptor.forClass(SecurityContext.class);
        verify(contentService).get(trusted.capture(), eq(1001L), eq(9007199254740993L));
        assertThat(trusted.getValue().appId()).isEqualTo(22L);
    }

    @Test
    void listsAndGetsSkillDefinitionsWithReadPermission() throws Exception {
        when(skillService.list(any(), eq(io.saasforge.metadata.MetadataScope.TENANT), eq(20), eq(0L)))
                .thenReturn(new AgentSkillViews.DefinitionPage(List.of(definitionSummary()), null));
        when(skillService.get(any(), eq(1001L)))
                .thenReturn(definitionDetail());

        mockMvc.perform(get("/api/v1/agent-skills")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].definitionId").value("1001"))
                .andExpect(jsonPath("$.data.items[0].skillCode").value("document-basics"))
                .andExpect(jsonPath("$.data.nextDefinitionId").doesNotExist());
        assertAuthorization("agent:skill:read", "agent:skill");

        mockMvc.perform(get("/api/v1/agent-skills/1001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.definition.definitionId").value("1001"))
                .andExpect(jsonPath("$.data.releases[0].releaseId").value("2001"))
                .andExpect(jsonPath("$.data.releases[0].metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.releases[0].scope").doesNotExist())
                .andExpect(content().string(not(containsString("Use HK TCSP checklist"))));
        assertAuthorization("agent:skill:read", "agent:skill");
    }

    @Test
    void appCatalogUsesTrustedAppAndPreservesStringCursor() throws Exception {
        when(skillService.list(any(), eq(io.saasforge.metadata.MetadataScope.APP), eq(10), eq(9007199254740993L)))
                .thenReturn(new AgentSkillViews.DefinitionPage(List.of(definitionSummary()), 9007199254740995L));
        mockMvc.perform(get("/api/v1/agent-skills")
                        .param("metadataScope", "APP").param("pageSize", "10")
                        .param("afterDefinitionId", "9007199254740993")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nextDefinitionId").value("9007199254740995"));
        ArgumentCaptor<SecurityContext> trusted = ArgumentCaptor.forClass(SecurityContext.class);
        verify(skillService).list(trusted.capture(), eq(io.saasforge.metadata.MetadataScope.APP), eq(10), eq(9007199254740993L));
        assertThat(trusted.getValue().appId()).isEqualTo(22L);
        assertAuthorization("agent:skill:read", "agent:skill");
    }

    @Test
    void rejectsUnknownCatalogScope() throws Exception {
        mockMvc.perform(get("/api/v1/agent-skills").param("metadataScope", "GLOBAL")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:read")))))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(skillService);
    }

    @Test
    void createsSkillDefinitionAndReleaseWithoutClientScopeOrSecretFields() throws Exception {
        mockMvc.perform(post("/api/v1/agent-skills")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "metadataScope": "TENANT",
                                  "code": "document-basics",
                                  "name": "Workflow Basics",
                                  "tenantId": "999"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(skillService);

        when(skillService.create(any(), any())).thenReturn(definitionDetail());
        mockMvc.perform(post("/api/v1/agent-skills")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "metadataScope": "TENANT",
                                  "code": "document-basics",
                                  "name": "Workflow Basics",
                                  "description": "HK filing guide"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.definition.skillCode").value("document-basics"));

        ArgumentCaptor<AgentSkillCommands.CreateDefinition> definitionCaptor =
                ArgumentCaptor.forClass(AgentSkillCommands.CreateDefinition.class);
        verify(skillService).create(any(), definitionCaptor.capture());
        assertThat(definitionCaptor.getValue().scope()).isEqualTo(io.saasforge.metadata.MetadataScope.TENANT);
        assertThat(definitionCaptor.getValue().code()).isEqualTo("document-basics");
        assertAuthorization("agent:skill:manage", "agent:skill");

        when(skillService.createRelease(any(), any())).thenReturn(releaseDetail());
        mockMvc.perform(post("/api/v1/agent-skills/1001/releases")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "metadataScope": "TENANT",
                                  "body": "Use HK TCSP checklist",
                                  "resourceRefs": [{"type":"MCP_RESOURCE","connectionCode":"hk-registry","uri":"mcp://registry/company-act"}],
                                  "applicability": {"match":{"taskType":"company-incorporation"}},
                                  "skillRefs": [{"skillCode":"hk-filing-basics","releaseNo":1}],
                                  "capabilityRefs": [{"capabilityCode":"platform.todo.list-own-open","capabilityVersion":1}],
                                  "idempotencyKey": "skill-release-key-1"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.releaseId").value("2001"))
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist())
                .andExpect(jsonPath("$.data.bodyAvailable").value(true))
                .andExpect(jsonPath("$.data.skillDependencies[0].skillCode").value("hk-filing-basics"))
                .andExpect(jsonPath("$.data.capabilityDependencies[0].capabilityCode").value("platform.todo.list-own-open"))
                .andExpect(content().string(not(containsString("Use HK TCSP checklist"))));

        ArgumentCaptor<AgentSkillCommands.CreateRelease> releaseCaptor =
                ArgumentCaptor.forClass(AgentSkillCommands.CreateRelease.class);
        verify(skillService).createRelease(any(), releaseCaptor.capture());
        assertThat(releaseCaptor.getValue().definitionId()).isEqualTo(1001L);
        assertThat(releaseCaptor.getValue().resourceRefs()).hasSize(1);
        assertThat(releaseCaptor.getValue().skillRefs())
                .containsExactly(new AgentSkillRef("hk-filing-basics", 1));
        assertAuthorization("agent:skill:manage", "agent:skill");
    }

    @Test
    void publishesAndRetiresSkillReleaseWithDedicatedPublishPermission() throws Exception {
        when(skillService.publish(any(), any())).thenReturn(releaseDetail());
        when(skillService.retire(any(), any())).thenReturn(receipt(AgentSkillAction.RETIRE));

        mockMvc.perform(post("/api/v1/agent-skills/1001/releases/2001/publish")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:publish"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"metadataScope":"TENANT","expectedVersionNo":"0"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.releaseId").value("2001"))
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist());
        assertAuthorization("agent:skill:publish", "agent:skill");

        mockMvc.perform(post("/api/v1/agent-skills/1001/releases/2001/retire")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:publish"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"metadataScope":"TENANT","expectedVersionNo":"1","reason":"end of use","idempotencyKey":"op-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operationId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.action").value("RETIRE"))
                .andExpect(jsonPath("$.data.status").value("RETIRED"))
                .andExpect(jsonPath("$.data.versionNo").value("2"))
                .andExpect(jsonPath("$.data.releaseId").value("2001"))
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist());
        assertAuthorization("agent:skill:publish", "agent:skill");
    }

    @Test
    void stagedSkillAbandonmentUsesManageAndReturnsItsOwnNonRetirementReceipt() throws Exception {
        when(skillService.abandon(any(), any())).thenReturn(receipt(AgentSkillAction.ABANDON));
        mockMvc.perform(post("/api/v1/agent-skills/1001/releases/2001/abandon")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:manage"))))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"metadataScope":"TENANT","expectedVersionNo":"1","reason":"discard","idempotencyKey":"op-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.action").value("ABANDON"))
                .andExpect(jsonPath("$.data.status").value("ABANDONED"))
                .andExpect(jsonPath("$.data.releaseId").value("2001"));
        assertAuthorization("agent:skill:manage", "agent:skill");
    }

    @Test
    void securityRetireAndDeleteHaveDistinctPermissionsAndPrivateOperationReceipts() throws Exception {
        String body = """
                {"metadataScope":"TENANT","expectedVersionNo":"1","reason":" revoke access ","idempotencyKey":"op-1"}
                """;
        when(skillService.securityRetire(any(), any())).thenReturn(receipt(AgentSkillAction.SECURITY_RETIRE));
        when(skillService.deleteEmpty(any(), any())).thenReturn(receipt(AgentSkillAction.DELETE_EMPTY));
        when(skillService.operation(any(), eq(io.saasforge.metadata.MetadataScope.TENANT), eq("op-1")))
                .thenReturn(receipt(AgentSkillAction.DELETE_EMPTY));
        mockMvc.perform(post("/api/v1/agent-skills/1001/releases/2001/security-retire")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:security-retire"))))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.action").value("SECURITY_RETIRE"))
                .andExpect(jsonPath("$.data.reason").doesNotExist());
        assertAuthorization("agent:skill:security-retire", "agent:skill");
        mockMvc.perform(post("/api/v1/agent-skills/1001/delete-empty")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:delete"))))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.action").value("DELETE_EMPTY"))
                .andExpect(jsonPath("$.data.definitionId").value("1001"))
                .andExpect(jsonPath("$.data.releaseId").doesNotExist());
        assertAuthorization("agent:skill:delete", "agent:skill");
        mockMvc.perform(get("/api/v1/agent-skills/operations/op-1")
                        .param("metadataScope", "TENANT")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:skill:read")))))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.status").value("DELETED"))
                .andExpect(jsonPath("$.data.impactSnapshot").doesNotExist());
        assertAuthorization("agent:skill:read", "agent:skill");
    }

    private static AgentSkillViews.Operation receipt(AgentSkillAction action) {
        boolean deletion = action == AgentSkillAction.DELETE_EMPTY;
        return new AgentSkillViews.Operation(9007199254740993L, "op-1", action, "TENANT",
                1001L, deletion ? null : 2001L, deletion ? "DELETED" : action == AgentSkillAction.ABANDON ? "ABANDONED" : "RETIRED", 2L, NOW);
    }

    @Test
    void rejectsCustomerApiKeyAndMissingPermissionBeforeSkillServiceCall() throws Exception {
        mockMvc.perform(get("/api/v1/agent-skills")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customerContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));

        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/agent-skills")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey test-api-key"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get("/api/v1/agent-skills")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(skillService);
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
                List.of(new SecurityDataScope("agent:skill", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-skill-web",
                AuthenticationMethod.BEARER
        );
    }

    private static AgentSkillViews.DefinitionDetail definitionDetail() {
        return new AgentSkillViews.DefinitionDetail(definitionSummary(), List.of(releaseDetail()));
    }

    private static AgentSkillViews.DefinitionSummary definitionSummary() {
        return new AgentSkillViews.DefinitionSummary(
                1001L,
                "TENANT",
                "document-basics",
                "Workflow Basics",
                "HK filing guide",
                AgentSkillDefinitionStatus.ACTIVE,
                1,
                2L,
                NOW,
                NOW
        );
    }

    private static AgentSkillViews.ReleaseDetail releaseDetail() {
        return new AgentSkillViews.ReleaseDetail(
                2001L,
                1001L,
                "TENANT",
                1,
                AgentSkillReleaseStatus.ACTIVE,
                true,
                23,
                "a".repeat(64),
                "b".repeat(64),
                "c".repeat(64),
                List.of(new AgentSkillViews.SkillDependencyView(3001L, "hk-filing-basics", 1)),
                List.of(new AgentSkillViews.CapabilityDependencyView(4001L, "platform.todo.list-own-open", 1)),
                "skill-release-key-1",
                "d".repeat(64),
                "e".repeat(64),
                PrincipalType.SYS_USER,
                501L,
                NOW,
                PrincipalType.SYS_USER,
                501L,
                NOW,
                null,
                null,
                null,
                1L
        );
    }
}
