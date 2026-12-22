package io.saasforge.app.cache.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.cache.application.CachePolicyRefreshService;
import io.saasforge.cache.application.CacheRefreshResult;
import io.saasforge.cache.core.CachePolicySaveResult;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.core.CachePolicyPublication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import java.time.Instant;
import java.util.Map;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = CachePolicyController.class, properties = {"saasforge.auth.token-secret=cache-policy-test-secret-with-enough-length", "saasforge.auth.token-ttl=30m"})
@Import({CachePolicyWebMapper.class, io.saasforge.ai.autoconfigure.AiCacheAutoConfiguration.class})
class CachePolicyWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean CachePolicyManagementService service;
    @MockitoBean CachePolicyRefreshService refresh;
    @MockitoBean io.saasforge.cache.core.CacheSceneRegistry scenes;
    @MockitoBean io.saasforge.cache.adapter.metadata.CachePolicyMetadataAccessPolicy access;
    @Test void rejectsLegacySelectorEvenAlongsideCurrentMetadataScope() throws Exception {
        mockMvc.perform(get("/api/v1/cache/policies").param("metadataScope", "APP").param("scope", "GLOBAL")
                        .header("Authorization", bearer())).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @Test void sceneCatalogProvidesTheCompleteDeclaredDefaultWithStringCapacity() throws Exception {
        when(scenes.scenes()).thenReturn(java.util.List.of(io.saasforge.cache.adapter.metadata.MetadataContentCache.SCENE));
        mockMvc.perform(get("/api/v1/cache/scenes").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].defaultPolicy.mode").value("LOCAL"))
                .andExpect(jsonPath("$.data[0].defaultPolicy.localTtlSeconds").value(60))
                .andExpect(jsonPath("$.data[0].defaultPolicy.maximumWeightBytes").value("16777216"));
    }
    @Test void nativeSceneCatalogDescribesResourceOwnedExactContent() throws Exception {
        when(scenes.scenes()).thenReturn(java.util.List.of(io.saasforge.ai.adapter.persistence.mybatis.AiPromptContentDefinition.DEFINITION.scene()));
        mockMvc.perform(get("/api/v1/cache/scenes").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].resourceType").value("AI_PROMPT"))
                .andExpect(jsonPath("$.data[0].displayName").value("AI 提示词正文"))
                .andExpect(jsonPath("$.data[0].exactReadOnlyContent").value(true));
    }
    private static final String BODY = """
            {"expectedVersion":"0","policy":{"mode":"LOCAL","localTtlSeconds":10,"redisTtlSeconds":30,"negativeTtlSeconds":0,
             "maximumEntries":100,"maximumWeightBytes":"1048576","maximumEntryBytes":1024,"allowSourceFallback":true}}
            """;
    @Test void savedDraftReturnsStringIdsWithoutInspectingRuntimeRefresh() throws Exception {
        var scope = CachePolicyScope.app(1L);
        when(service.save(any(), any())).thenReturn(new CachePolicySaveResult(scope, "content", 2102946655291572226L, 1, 4, 2102946655291572227L));
        when(refresh.currentResult()).thenReturn(new CacheRefreshResult(false, Map.of(scope, 3L), Instant.now(), "REFRESH_FAILED"));
        mockMvc.perform(put("/api/v1/cache/policies/content").param("metadataScope", "APP").header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.savedRevision").value("4"))
                .andExpect(jsonPath("$.data.appliedRevision").value("0"))
                .andExpect(jsonPath("$.data.policyId").value("2102946655291572226"))
                .andExpect(jsonPath("$.data.configurationStatus").value("DRAFT"));
        verifyNoInteractions(refresh);
    }
    @Test void unexpectedStatusFailureCannotTurnCommittedPublicationIntoFailure() throws Exception {
        when(service.publish(any(), any(), any(), any(), any())).thenReturn(new CachePolicySaveResult(CachePolicyScope.app(1L), "content", 9L, 1, 4, 10L));
        when(refresh.currentResult()).thenThrow(new IllegalStateException("fixture refresh failure"));
        mockMvc.perform(post("/api/v1/cache/policies/content/publish").param("metadataScope", "APP").header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content("{\"metadataRevisionId\":\"10\",\"expectedContentRevision\":\"10\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.savedRevision").value("4"))
                .andExpect(jsonPath("$.data.configurationStatus").value("PENDING"));
    }
    @Test void saveResponseDoesNotInvokeOrWaitForRefresh() throws Exception {
        var scope = CachePolicyScope.app(1L);
        when(service.save(any(), any())).thenReturn(new CachePolicySaveResult(scope, "content", 9L, 1, 4, 10L));
        when(refresh.refresh()).thenAnswer(call -> {
            Thread.sleep(2000);
            return new CacheRefreshResult(false, Map.of(scope, 3L), Instant.now(), "REFRESH_FAILED");
        });
        when(refresh.currentResult()).thenReturn(new CacheRefreshResult(false, Map.of(scope, 3L), Instant.now(), "REFRESH_FAILED"));
        org.junit.jupiter.api.Assertions.assertTimeout(java.time.Duration.ofSeconds(1), () ->
                mockMvc.perform(put("/api/v1/cache/policies/content").param("metadataScope", "APP").header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.data.savedRevision").value("4"))
                        .andExpect(jsonPath("$.data.configurationStatus").value("DRAFT")));
        verifyNoInteractions(refresh);
    }
    @Test void deletedPoliciesRetainPublicationVersionForRecreation() throws Exception {
        when(service.publications(any(), any())).thenReturn(java.util.List.of(
                new CachePolicyPublication(9L, CachePolicyScope.app(1L), "content", null, 10L, 4)));
        mockMvc.perform(get("/api/v1/cache/policy-publications").param("metadataScope", "APP").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].sceneCode").value("content"))
                .andExpect(jsonPath("$.data[0].versionNo").value("4"))
                .andExpect(jsonPath("$.data[0].publishedRevisionId").value("10"));
    }
    @Test void publicationRejectsNumericRevisionAndForgedActor() throws Exception {
        for (String body : java.util.List.of("{\"metadataRevisionId\":10,\"expectedContentRevision\":\"10\"}",
                "{\"metadataRevisionId\":\"10\",\"expectedContentRevision\":\"10\",\"actorId\":\"42\"}")) {
            mockMvc.perform(post("/api/v1/cache/policies/content/publish").param("metadataScope", "APP").header("Authorization", bearer())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }
    @Test void numericVersionAndForgedActorAreRejected() throws Exception {
        for (String invalid : java.util.List.of(BODY.replace("\"expectedVersion\":\"0\"", "\"expectedVersion\":0"), ("{\"actorId\":\"42\"," + BODY.substring(1)))) {
            mockMvc.perform(put("/api/v1/cache/policies/content").param("metadataScope", "APP").header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content(invalid)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }
}
