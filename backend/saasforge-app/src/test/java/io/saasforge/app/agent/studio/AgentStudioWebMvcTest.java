package io.saasforge.app.agent.studio;

import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.application.studio.AgentDraftCommands;
import io.saasforge.agent.application.studio.AgentDraftService;
import io.saasforge.agent.application.studio.AgentDraftViews;
import io.saasforge.agent.application.studio.AgentStudioShellService;
import io.saasforge.agent.application.studio.AgentStudioVersionQueryService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.definition.AgentConversationExperience;
import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.port.metadata.AgentStudioResourceValidationPort;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AgentStudioController.class,
        properties = {
                "saasforge.auth.token-secret=agent-studio-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AgentStudioWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private AgentDraftService service;
    @MockitoBean
    private AgentStudioResourceValidationPort resources;
    @MockitoBean
    private AgentStudioShellService shellService;
    @MockitoBean
    private AgentStudioResourceCatalogService catalog;
    @MockitoBean
    private AgentStudioVersionQueryService versions;

    @MockitoBean
    private AgentPreviewService preview;

    @Test
    void recoversOriginalPreviewWithoutReadingOrMaterializingTheCurrentDraft() throws Exception {
        var result = new SubmitAgentRunResult(301L, 302L, 9007199254740993L, 304L, 1,
                AgentRunStatus.SUCCEEDED, false, true);
        when(preview.findReceipt(any(), eq(101L), eq(null), eq("preview-1")))
                .thenReturn(Optional.of(result));
        var auth = bearer(context(Set.of("agent:definition:preview")));
        String path = "/api/v1/agent-definitions/101/studio/draft/preview-runs/receipt";
        mockMvc.perform(get(path).param("idempotencyKey", "preview-1").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.threadId").value("301"))
                .andExpect(jsonPath("$.data.runId").value("9007199254740993"));
        mockMvc.perform(get(path).param("idempotencyKey", "unknown").param("threadId", "301")
                        .header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));
        verify(preview).findReceipt(any(), eq(101L), eq(301L), eq("unknown"));
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"APP", "TENANT"})
    void serializesVersionHistoryWithCurrentMetadataOwnershipAndUnchangedExecutionLimits(String metadataScope) throws Exception {
        var release = historyRelease(metadataScope);
        var alias = new AgentDefinitionViews.AliasView(9007199254740999L, 101L, "main", 9007199254740993L,
                AgentAliasStatus.ACTIVE, 7L, Instant.parse("2026-09-17T09:00:00Z"), null, null, 9007199254740994L);
        when(versions.history(any(), eq(101L))).thenReturn(new AgentStudioVersionQueryService.VersionHistory(
                101L, List.of(release), List.of(alias)));

        mockMvc.perform(get("/api/v1/agent-definitions/101/studio/versions")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:definition:read")))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.definitionId").value("101"))
                .andExpect(jsonPath("$.data.releases[0].metadataScope").value(metadataScope))
                .andExpect(jsonPath("$.data.releases[0].scope").doesNotExist())
                .andExpect(jsonPath("$.data.releases[0].releaseId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.releases[0].definitionId").value("101"))
                .andExpect(jsonPath("$.data.releases[0].versionNo").value("9007199254740994"))
                .andExpect(jsonPath("$.data.releases[0].content.modelProfileCode").value("structured-default"))
                .andExpect(jsonPath("$.data.releases[0].content.allowedPrincipalTypes[0]").value("SYS_USER"))
                .andExpect(jsonPath("$.data.releases[0].content.allowedAuthenticationMethods[0]").value("BEARER"))
                .andExpect(jsonPath("$.data.releases[0].content.audiences[0]").value("admin-web"))
                .andExpect(jsonPath("$.data.releases[0].content.maxModelTurns").value(4))
                .andExpect(jsonPath("$.data.releases[0].content.maxToolCalls").value(8))
                .andExpect(jsonPath("$.data.releases[0].content.maxWriteActions").value(1))
                .andExpect(jsonPath("$.data.releases[0].content.maxWallClockMillis").value("300000"))
                .andExpect(jsonPath("$.data.releases[0].content.maxInputTokens").value("16000"))
                .andExpect(jsonPath("$.data.releases[0].content.maxOutputTokens").value("2000"))
                .andExpect(jsonPath("$.data.releases[0].content.maxOutputBytes").value("65536"))
                .andExpect(jsonPath("$.data.releases[0].content.systemInstruction").doesNotExist())
                .andExpect(jsonPath("$.data.releases[0].content.systemInstructionDigest").value("d".repeat(64)))
                .andExpect(jsonPath("$.data.releases[0].capabilityBindings[0].capabilityVersionId").value("9007199254740995"))
                .andExpect(jsonPath("$.data.releases[0].skillBindings[0].skillReleaseId").value("9007199254740997"))
                .andExpect(jsonPath("$.data.aliases[0].aliasId").value("9007199254740999"))
                .andExpect(jsonPath("$.data.aliases[0].releaseId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.aliases[0].versionNo").value("9007199254740994"));

        ArgumentCaptor<SecurityContext> trusted = ArgumentCaptor.forClass(SecurityContext.class);
        verify(versions).history(trusted.capture(), eq(101L));
        assertThat(trusted.getValue().appId()).isEqualTo(22L);
        assertThat(trusted.getValue().tenantId()).isEqualTo(11L);
        assertThat(trusted.getValue().actor().actorId()).isEqualTo(7L);
    }

    @Test
    void rejectsVersionHistoryWithoutReadPermissionBeforeQuery() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/agent-definitions/101/studio/versions")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of()))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(versions);
    }

    @ParameterizedTest
    @ValueSource(strings = {"APP", "TENANT"})
    void returnsSafeShellToReadOnlyUsersWithoutPlaintextDraftContent(String metadataScope) throws Exception {
        when(shellService.get(any(), eq(101L))).thenReturn(new AgentStudioShellService.Shell(
                new AgentStudioShellService.DefinitionSummary(
                        101L, "support", "Support", null, metadataScope, "ACTIVE", 2, 3L
                ),
                new AgentStudioShellService.DraftSummary(
                        true, 501L, 601L, java.util.Map.of("hasInstruction", true),
                        602L, 4L, "a".repeat(64), 4L, Instant.parse("2026-09-17T09:00:00Z")
                ),
                new AgentStudioShellService.PublishedSummary(701L, "prod", 601L, 2L),
                new AgentStudioShellService.PermissionSummary(false, false, false)
        ));

        mockMvc.perform(get("/api/v1/agent-definitions/101/studio")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:definition:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.definition.definitionId").value("101"))
                .andExpect(jsonPath("$.data.definition.metadataScope").value(metadataScope))
                .andExpect(jsonPath("$.data.definition.scope").doesNotExist())
                .andExpect(jsonPath("$.data.draft.draftId").value("501"))
                .andExpect(jsonPath("$.data.draft.safeSummary.hasInstruction").value(true))
                .andExpect(jsonPath("$.data.draft.content").doesNotExist());

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"APP", "TENANT"})
    void serializesStudioCapabilitiesWithCurrentMetadataOwnershipContract(String metadataScope) throws Exception {
        var capability = new AgentDefinitionViews.CapabilityView(
                9007199254740993L, metadataScope, "calculator", 1, AgentCapabilityExecutionTarget.MCP,
                AgentCapabilityVersionStatus.ACTIVE, AgentDataClassification.INTERNAL, Set.of("agent:mcp:read"),
                Set.of(PrincipalType.SYS_USER), Set.of(AuthenticationMethod.BEARER), Set.of("admin-web"),
                AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE, AgentCapabilityIdempotencyMode.IDEMPOTENT,
                10000L, 8192L, 8192L, "a".repeat(64), Instant.parse("2026-10-15T10:00:00Z"));
        when(catalog.list(any(), eq(101L), eq(new AgentStudioResourceCatalogService.Query(null, 500L, "invoice", List.of(301L)))))
                .thenReturn(new AgentStudioResourceCatalogService.Resources(
                List.of(new AgentDefinitionViews.ModelProfileView("structured-default", 16000, 2000)),
                List.of(capability), List.of(), List.of(), 9007199254740994L, 9007199254740995L));

        mockMvc.perform(get("/api/v1/agent-definitions/101/studio/resources")
                        .param("afterSkillDefinitionId", "500").param("skillKeyword", "invoice").param("skillReleaseIds", "301")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:definition:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.models[0].code").value("structured-default"))
                .andExpect(jsonPath("$.data.capabilities[0].capabilityVersionId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.capabilities[0].metadataScope").value(metadataScope))
                .andExpect(jsonPath("$.data.capabilities[0].scope").doesNotExist())
                .andExpect(jsonPath("$.data.nextSkillDefinitionId").value("9007199254740995"))
                .andExpect(jsonPath("$.data.nextCapabilityVersionId").value("9007199254740994"))
                .andExpect(jsonPath("$.data.knowledgeProfiles").doesNotExist());
    }

    @Test
    void doesNotExposeLocalDraftEvaluationEndpoint() throws Exception {
        mockMvc.perform(post("/api/v1/agent-definitions/101/studio/draft/evaluations")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:evaluation:execute"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedDraftVersionNo":"1","datasetVersionId":"901","operationKey":"evaluation-1"}
                                """))
                .andExpect(status().isNotFound());
    }

    @Test
    void readsPlaintextDraftWithNoStoreAndStringIds() throws Exception {
        when(service.get(any(), eq(101L))).thenReturn(view(AgentDraftContent.empty()));

        mockMvc.perform(get("/api/v1/agent-definitions/101/studio/draft")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:definition:manage")))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.draftId").value("501"))
                .andExpect(jsonPath("$.data.definitionId").value("101"))
                .andExpect(jsonPath("$.data.persisted").value(true))
                .andExpect(jsonPath("$.data.content.retentionPolicy.messageContent").value("PT168H"))
                .andExpect(jsonPath("$.data.content.retentionPolicy.toolArguments").value("PT72H"))
                .andExpect(jsonPath("$.data.content.timingPolicy.approvalTtl").value("PT2M"))
                .andExpect(jsonPath("$.data.content.knowledgePolicy").doesNotExist())
                .andExpect(jsonPath("$.data.content.memoryPolicy").doesNotExist());

    }

    @Test
    void rejectsPlaintextDraftReadWithoutManagePermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/agent-definitions/101/studio/draft")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:definition:read")))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    @Test
    void rejectsClientScopeBeforeServiceCall() throws Exception {
        mockMvc.perform(put("/api/v1/agent-definitions/101/studio/draft")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedVersionNo":"0",
                                  "mutationId":"m-1",
                                  "appId":"999",
                                  "content":{}
                                }
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service, resources);
    }

    @Test
    void authorizesAvatarFileCodeAndPassesOnlyInternalFileId() throws Exception {
        when(resources.resolveAvatarFileId(any(), eq(101L), eq("avatar-file"))).thenReturn(808L);
        when(service.save(any(), eq(101L), any())).thenReturn(view(withAvatar(808L)));

        String content = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()
                .writeValueAsString(AgentDraftContent.empty());
        mockMvc.perform(put("/api/v1/agent-definitions/101/studio/draft")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersionNo":"0","mutationId":"m-1","avatarFileCode":"avatar-file","content":%s}
                                """.formatted(content)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.conversationExperience.avatarFileId").value("808"));

        ArgumentCaptor<AgentDraftCommands.SaveDraft> captor =
                ArgumentCaptor.forClass(AgentDraftCommands.SaveDraft.class);
        verify(service).save(any(), eq(101L), captor.capture());
        assertThat(captor.getValue().content().conversationExperience().avatarFileId()).isNull();
        assertThat(captor.getValue().authorizedAvatarFileId()).isEqualTo(808L);
    }

    @Test
    void resetsDraftFromSelectedReleaseUsingTrustedSessionContext() throws Exception {
        when(service.reset(any(), eq(101L), any())).thenReturn(new AgentDraftViews.DraftView(
                501L, 101L, "TENANT", true, 9007199254740993L, AgentDraftContent.empty(),
                null, null, null, 9007199254740994L, Instant.parse("2026-09-17T09:00:00Z")
        ));

        mockMvc.perform(post("/api/v1/agent-definitions/101/studio/draft/reset")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersionNo":"9007199254740993","releaseId":"9007199254740993","mutationId":"reset-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.baseReleaseId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.versionNo").value("9007199254740994"));

        ArgumentCaptor<SecurityContext> context = ArgumentCaptor.forClass(SecurityContext.class);
        ArgumentCaptor<AgentDraftCommands.ResetDraft> command = ArgumentCaptor.forClass(AgentDraftCommands.ResetDraft.class);
        verify(service).reset(context.capture(), eq(101L), command.capture());
        assertThat(context.getValue().appId()).isEqualTo(22L);
        assertThat(context.getValue().tenantId()).isEqualTo(11L);
        assertThat(context.getValue().actor().actorId()).isEqualTo(7L);
        assertThat(context.getValue().sessionId()).isNotNull();
        assertThat(command.getValue().releaseId()).isEqualTo(9007199254740993L);
        assertThat(command.getValue().expectedVersionNo()).isEqualTo(9007199254740993L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"actorId", "appId", "tenantId", "sourceAppId", "createdBy", "updatedBy", "versionNo", "baseReleaseId"})
    void rejectsResetIdentityAndReadOnlyFieldsBeforeCallingService(String field) throws Exception {
        mockMvc.perform(post("/api/v1/agent-definitions/101/studio/draft/reset")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:definition:manage"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersionNo":"1","releaseId":"601","mutationId":"reset-1","%s":"999"}
                                """.formatted(field)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service, resources);
    }

    @Test
    void rejectsDraftResetForAReadOnlyUser() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/agent-definitions/101/studio/draft/reset")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context(Set.of("agent:definition:read"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersionNo":"1","releaseId":"601","mutationId":"reset-1"}
                                """))
                .andExpect(status().isForbidden());

        verifyNoInteractions(service, resources);
    }

    private static AgentDraftViews.DraftView view(AgentDraftContent content) {
        return new AgentDraftViews.DraftView(
                501L, 101L, "TENANT", true, null, content,
                null, null, null, 1L, Instant.parse("2026-09-17T09:00:00Z")
        );
    }

    private static AgentDefinitionViews.ReleaseDetail historyRelease(String metadataScope) {
        return new AgentDefinitionViews.ReleaseDetail(9007199254740993L, 101L, metadataScope, 1, AgentReleaseStatus.ACTIVE,
                new AgentDefinitionViews.ReleaseContentView("structured-default", Set.of("MULTI_MESSAGE", "NATIVE_TOOL_CALLING", "STRUCTURED_OUTPUT"),
                        AgentDataClassification.INTERNAL, AgentDataClassification.INTERNAL, "c".repeat(64),
                        new AgentDefinitionViews.RetentionPolicyView("PT168H", "PT72H", "PT72H", "PT24H"),
                        new AgentDefinitionViews.TimingPolicyView("PT2M"), Set.of("admin-web"),
                        Set.of(PrincipalType.SYS_USER), Set.of(AuthenticationMethod.BEARER),
                        4, 8, 1, 300000L, 16000L, 2000L, 65536L, AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE, true, 23, "d".repeat(64)),
                List.of(new AgentDefinitionViews.CapabilityBindingView(9007199254740995L, "calculator", 1,
                        AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE)),
                List.of(new AgentDefinitionViews.SkillBindingView(9007199254740997L, "guide", 1, "e".repeat(64))),
                "release-1", "f".repeat(64), "a".repeat(64), 7L, Instant.parse("2026-09-17T09:00:00Z"),
                7L, Instant.parse("2026-09-17T09:00:00Z"), null, null, 9007199254740994L);
    }

    private static AgentDraftContent withAvatar(Long avatarFileId) {
        AgentDraftContent content = AgentDraftContent.empty();
        AgentConversationExperience experience = content.conversationExperience();
        return new AgentDraftContent(
                content.modelProfileCode(), content.modelParameterOverrides(), content.systemInstruction(),
                content.inputMessageClassification(), content.outputMessageClassification(), content.outputSchema(),
                content.retentionPolicy(), content.timingPolicy(), content.audiences(), content.allowedPrincipalTypes(),
                content.allowedAuthenticationMethods(), content.maxModelTurns(), content.maxToolCalls(),
                content.maxWriteActions(), content.maxWallClockMillis(), content.maxInputTokens(),
                content.maxOutputTokens(), content.maxOutputBytes(), content.minimumRiskLevel(),
                content.minimumApprovalMode(),
                new AgentConversationExperience(
                        avatarFileId, experience.prologue(), experience.suggestedQuestions(), experience.suggestReplies()
                ),
                content.capabilityBindings(), content.skillBindings()
        );
    }

    private static SecurityContext context(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(11L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7L, "Ada", "INTERNAL"),
                Set.of("AGENT_MANAGER"),
                permissions,
                List.of(new SecurityDataScope("agent:definition", DataScopeType.ALL, null)),
                null, Set.of(), Set.of(), "trace-studio", AuthenticationMethod.BEARER
        );
    }
}
