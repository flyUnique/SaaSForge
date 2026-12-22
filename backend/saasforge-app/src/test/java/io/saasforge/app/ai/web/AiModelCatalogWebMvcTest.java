package io.saasforge.app.ai.web;

import io.saasforge.ai.application.AiModelCatalogApplicationService;
import io.saasforge.ai.application.AiModelCatalogPage;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfileSettings;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers=AiModelCatalogController.class, properties={
        "saasforge.auth.token-secret=ai-model-catalog-test-secret-at-least-thirty-two", "saasforge.auth.token-ttl=30m"})
class AiModelCatalogWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean AiModelCatalogApplicationService service;
    private static final String CONFIG = "\"modelName\":\"gateway-model\",\"maxInputTokens\":16000,\"maxOutputTokens\":2000,"
            + "\"inputModalities\":[\"TEXT\"],\"imageInputTokenReserve\":4096,\"audioInputTokenReserve\":8192,\"enabled\":true";
    @Test void listsScopedPageWithStringVersionsAndTotals() throws Exception {
        when(service.list(any(),eq(1),eq(20),eq("query"))).thenReturn(new AiModelCatalogPage<>(List.of(profile()),1L,1,20));
        mockMvc.perform(get("/api/v1/ai/models?search=query").header(HttpHeaders.AUTHORIZATION,bearer(context("ai:model:read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].versionNo").value("0"))
                .andExpect(jsonPath("$.data.total").value("1")).andExpect(jsonPath("$.data.totalPages").value("1"))
                .andExpect(jsonPath("$.data.hasNext").value(false)).andExpect(jsonPath("$.data.items[0].modelName").value("gateway-model"));
        var captor=ArgumentCaptor.forClass(SecurityContext.class);
        verify(service).list(captor.capture(),eq(1),eq(20),eq("query"));
        assertThat(captor.getValue().appId()).isEqualTo(2L);
    }
    @Test void acceptsCreateWithoutVersionAndUpdateWithStringExpectedVersion() throws Exception {
        when(service.create(any(),eq("new"),any(),eq(true))).thenReturn(profile());
        when(service.update(any(),eq("new"),any(),eq(true),eq(0L))).thenReturn(profile());
        mockMvc.perform(post("/api/v1/ai/models").header(HttpHeaders.AUTHORIZATION,bearer(context("ai:model:write")))
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"new\","+CONFIG+"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.versionNo").value("0"));
        mockMvc.perform(put("/api/v1/ai/models/new").header(HttpHeaders.AUTHORIZATION,bearer(context("ai:model:write")))
                .contentType(MediaType.APPLICATION_JSON).content("{"+CONFIG+",\"expectedVersionNo\":\"0\"}"))
                .andExpect(status().isOk());
        verify(service).update(any(),eq("new"),any(),eq(true),eq(0L));
    }
    @Test void rejectsMissingVersionUntrustedActorAndAppOverridesAndCredentials() throws Exception {
        for(String body:List.of("{"+CONFIG+"}","{"+CONFIG+",\"expectedVersionNo\":\"0\",\"appId\":\"5\"}",
                "{"+CONFIG+",\"expectedVersionNo\":\"0\",\"createdBy\":\"5\"}",
                "{"+CONFIG+",\"expectedVersionNo\":\"0\",\"baseUrl\":\"https://evil.example\"}")) {
            mockMvc.perform(put("/api/v1/ai/models/new").header(HttpHeaders.AUTHORIZATION,bearer(context("ai:model:write")))
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }
    @Test void requiresReadPermissionBeforeCallingService() throws Exception {
        when(authorizationPort.authorize(any(),any())).thenReturn(io.saasforge.security.PermissionDecision.denied("AUTH_FORBIDDEN","missing permission"));
        mockMvc.perform(get("/api/v1/ai/models").header(HttpHeaders.AUTHORIZATION,bearer(context("ai:model:write"))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }
    @Test void returnsImmutableRevisionWithFullConfigurationAndTrustedActorAsStrings() throws Exception {
        var revision = new io.saasforge.ai.core.AiModelProfileRevision(99L,profile(),
                io.saasforge.ai.core.AiModelProfileRevision.Action.CREATE,77L,profile().updatedAt());
        when(service.revisions(any(),eq("new"),eq(1),eq(20)))
                .thenReturn(new AiModelCatalogPage<>(List.of(revision),1L,1,20));
        mockMvc.perform(get("/api/v1/ai/models/new/revisions").header(HttpHeaders.AUTHORIZATION,bearer(context("ai:model:read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].action").value("CREATE"))
                .andExpect(jsonPath("$.data.items[0].actorId").value("77"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("0"))
                .andExpect(jsonPath("$.data.items[0].imageInputTokenReserve").value(4096));
    }
    @Test void rejectsAppQueryOverridesAndOutOfRangePages() throws Exception {
        for(String query:List.of("appId=1","tenantId=2","pageSize=101","pageNo=0","pageNo=1&pageNo=2")) {
            mockMvc.perform(get("/api/v1/ai/models?"+query).header(HttpHeaders.AUTHORIZATION,bearer(context("ai:model:read"))))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    @Test void rejectsCustomersAndApiKeysBeforeManagementService() throws Exception {
        mockMvc.perform(get("/api/v1/ai/models").header(HttpHeaders.AUTHORIZATION,bearer(customerContext())))
                .andExpect(status().isForbidden());
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/ai/models").header(HttpHeaders.AUTHORIZATION,"ApiKey model-key"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private static AiManagedModelProfile profile() {
        var now=Instant.parse("2026-10-15T01:00:00Z");
        return new AiManagedModelProfile(1L,2L,"new",new AiModelProfileSettings("gateway-model",16000,2000,
                Set.of(AiInputModality.TEXT),4096,8192),true,0L,77L,77L,now,now, MetadataScope.APP, null);
    }
    private static SecurityContext context(String permission) {
        return new SecurityContext(new TenantContext(101L,"tenant","ADMIN","Tenant",0L),new AppContext(2L,"app-two","App Two",0L),
                new SecurityActor(PrincipalType.SYS_USER,77L,"Operator","INTERNAL"),Set.of(),Set.of(permission),
                List.of(new SecurityDataScope("ai:model",DataScopeType.ALL,null)),"trace");
    }
}
