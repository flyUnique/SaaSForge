package io.saasforge.app.ai.web;

import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.application.AiUseCaseManagementViews;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {AiUseCaseController.class, AiModelProfileCatalogController.class},
        properties = {
                "saasforge.auth.token-secret=ai-use-case-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AiUseCaseWebMvcTest extends AbstractWebMvcSliceTest {

    private static final Instant NOW = Instant.parse("2026-08-31T15:00:00Z");

    @MockitoBean
    private AiUseCaseManagementApplicationService service;

    @Test
    void listsUseCasesWithTrustedContextAndReadPermission() throws Exception {
        when(service.list(any())).thenReturn(List.of(summary()));

        mockMvc.perform(get("/api/v1/ai/use-cases")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].useCaseCode").value("document-summary"))
                .andExpect(jsonPath("$.data[0].scope").value("TENANT_OVERRIDE"))
                .andExpect(jsonPath("$.data[0].hasTenantOverride").value(true));

        ArgumentCaptor<SecurityContext> captor = ArgumentCaptor.forClass(SecurityContext.class);
        verify(service).list(captor.capture());
        assertThat(captor.getValue().appId()).isEqualTo(1L);
        assertThat(captor.getValue().tenantId()).isEqualTo(101L);
        assertAuthorization("ai:use-case:read");
    }

    @Test
    void returnsDetailWithStringVersionNoAndNoProviderSecrets() throws Exception {
        when(service.get(any(), eq("document-summary"))).thenReturn(detail());

        mockMvc.perform(get("/api/v1/ai/use-cases/document-summary")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantUseCase.versionNo").value("3"))
                .andExpect(jsonPath("$.data.tenantTemplates[0].versionNo").value("4"))
                .andExpect(jsonPath("$.data.tenantTemplates[0].systemPromptTemplate").value("tenant system"))
                .andExpect(contentWithoutSecrets());
    }

    @Test
    void listsModelSelectionMetadataWithoutCredentials() throws Exception {
        when(service.listModelProfiles(any())).thenReturn(List.of(
                new AiUseCaseManagementViews.ModelProfileSnapshot("structured-default", "gateway", "model-a",
                        List.of(AiInputModality.TEXT), 16000, 2000)
        ));

        mockMvc.perform(get("/api/v1/ai/model-profiles")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].code").value("structured-default"))
                .andExpect(jsonPath("$.data.items[0].maxInputTokens").value(16000))
                .andExpect(jsonPath("$.data.items[0].providerCode").value("gateway"))
                .andExpect(jsonPath("$.data.items[0].modelName").value("model-a"))
                .andExpect(jsonPath("$.data.items[0].inputModalities[0]").value("TEXT"))
                .andExpect(contentWithoutSecrets());
    }

    @Test
    void modelSelectionDirectoryUsesExplicitPaginationAndRejectsAppOverrides() throws Exception {
        when(service.listModelProfiles(any())).thenReturn(List.of(
                new AiUseCaseManagementViews.ModelProfileSnapshot("a", "gateway", "one", List.of(AiInputModality.TEXT), 100, 20),
                new AiUseCaseManagementViews.ModelProfileSnapshot("b", "gateway", "two", List.of(AiInputModality.TEXT), 100, 20),
                new AiUseCaseManagementViews.ModelProfileSnapshot("c", "gateway", "three", List.of(AiInputModality.TEXT), 100, 20)));
        mockMvc.perform(get("/api/v1/ai/model-profiles?pageNo=2&pageSize=1")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].code").value("b"))
                .andExpect(jsonPath("$.data.items.length()").value(1)).andExpect(jsonPath("$.data.total").value("3"))
                .andExpect(jsonPath("$.data.totalPages").value("3")).andExpect(jsonPath("$.data.hasNext").value(true));
        mockMvc.perform(get("/api/v1/ai/model-profiles?appId=2")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:read"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void switchesModelWithWritePermissionTrustedContextAndStringVersion() throws Exception {
        when(service.updateModelProfile(any(), eq("document-summary"), eq("alternate"), eq(3L))).thenReturn(detail());
        mockMvc.perform(put("/api/v1/ai/use-cases/document-summary/model-profile")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:write")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modelProfileCode\":\"alternate\",\"expectedUseCaseVersionNo\":\"3\"}"))
                .andExpect(status().isOk());
        var captor = ArgumentCaptor.forClass(SecurityContext.class);
        verify(service).updateModelProfile(captor.capture(), eq("document-summary"), eq("alternate"), eq(3L));
        assertThat(captor.getValue().appId()).isEqualTo(1L);
        assertThat(captor.getValue().tenantId()).isEqualTo(101L);
        assertThat(captor.getValue().actor().actorId()).isEqualTo(1001L);
        assertAuthorization("ai:use-case:write");
    }

    @Test
    void deniesModelSwitchWithoutWritePermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(put("/api/v1/ai/use-cases/document-summary/model-profile")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:read")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modelProfileCode\":\"alternate\",\"expectedUseCaseVersionNo\":\"3\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void rejectsModelSwitchWithoutExplicitVersion() throws Exception {
        mockMvc.perform(put("/api/v1/ai/use-cases/document-summary/model-profile")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:write")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modelProfileCode\":\"alternate\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void createOverrideRequiresWritePermission() throws Exception {
        when(service.createTenantOverride(any(), eq("document-summary"))).thenReturn(detail());

        mockMvc.perform(post("/api/v1/ai/use-cases/document-summary/tenant-override")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:write"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.useCaseCode").value("document-summary"));

        assertAuthorization("ai:use-case:write");
    }

    @Test
    void activateRequiresPublishPermissionAndStringVersions() throws Exception {
        when(service.activate(any(), eq("document-summary"), eq(1), eq(3L), eq(4L))).thenReturn(detail());

        mockMvc.perform(post("/api/v1/ai/use-cases/document-summary/templates/1/activate")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:publish")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedUseCaseVersionNo\":\"3\",\"expectedTemplateVersionNo\":\"4\"}"))
                .andExpect(status().isOk());

        verify(service).activate(any(), eq("document-summary"), eq(1), eq(3L), eq(4L));
        assertAuthorization("ai:use-case:publish");
    }

    @Test
    void deleteOverrideRequiresWritePermission() throws Exception {
        mockMvc.perform(delete("/api/v1/ai/use-cases/document-summary/tenant-override")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:write")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedUseCaseVersionNo\":\"3\"}"))
                .andExpect(status().isOk());

        verify(service).deleteTenantOverride(any(), eq("document-summary"), eq(3L));
        assertAuthorization("ai:use-case:write");
    }

    @Test
    void rejectsUnauthenticatedCustomerAndApiKey() throws Exception {
        mockMvc.perform(get("/api/v1/ai/use-cases"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/ai/use-cases")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customerContext())))
                .andExpect(status().isForbidden());

        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/ai/use-cases")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey ai-key"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    @Test
    void rejectsMissingReadPermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/ai/use-cases")
                        .header(HttpHeaders.AUTHORIZATION, bearer(context("ai:use-case:read"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(service);
    }

    private org.springframework.test.web.servlet.ResultMatcher contentWithoutSecrets() {
        return result -> {
            String body = result.getResponse().getContentAsString();
            assertThat(body).doesNotContain("hidden-model", "secret-provider", "api-key");
        };
    }

    private void assertAuthorization(String permissionCode) {
        ArgumentCaptor<AuthorizationRequest> captor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), captor.capture());
        AuthorizationRequest request = captor.getAllValues().getLast();
        assertThat(request.permissionCode()).isEqualTo(permissionCode);
        assertThat(request.resourceCode()).isEqualTo("ai:use-case");
        assertThat(request.requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    private static AiUseCaseManagementViews.UseCaseSummary summary() {
        return new AiUseCaseManagementViews.UseCaseSummary(
                "document-summary",
                AiExecutionMode.SYNC,
                "structured-default",
                1,
                true,
                AiUseCaseManagementViews.Scope.TENANT_OVERRIDE,
                true
        );
    }

    private static AiUseCaseManagementViews.UseCaseDetail detail() {
        return new AiUseCaseManagementViews.UseCaseDetail(
                "document-summary",
                snapshot(null, 1L),
                snapshot(101L, 3L),
                List.of(template(null, 1L, "shared system")),
                List.of(template(101L, 4L, "tenant system"))
        );
    }

    private static AiUseCaseManagementViews.UseCaseSnapshot snapshot(Long tenantId, Long versionNo) {
        return new AiUseCaseManagementViews.UseCaseSnapshot("document-summary", AiExecutionMode.SYNC, false, null, "structured-default", 1, true, versionNo, NOW, NOW);
    }

    private static AiUseCaseManagementViews.TemplateSnapshot template(Long tenantId, Long versionNo, String systemPrompt) {
        return new AiUseCaseManagementViews.TemplateSnapshot(
                1,
                systemPrompt,
                "user",
                "{\"type\":\"object\"}",
                "{\"type\":\"object\"}",
                new BigDecimal("0.1"),
                200,
                AiPromptTemplate.Status.DRAFT,
                versionNo,
                NOW,
                NOW
        );
    }

    private static SecurityContext context(String permission) {
        return new SecurityContext(
                new TenantContext(101L, "tenant-101", "TCSP", "Tenant 101", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "AI operator", "INTERNAL"),
                Set.of("OPS"),
                Set.of(permission),
                List.of(new SecurityDataScope("ai:use-case", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-ai-use-case-web",
                AuthenticationMethod.BEARER
        );
    }
}
