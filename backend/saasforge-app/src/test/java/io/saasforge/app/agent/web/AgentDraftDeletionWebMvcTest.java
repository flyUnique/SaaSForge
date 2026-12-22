package io.saasforge.app.agent.web;

import io.saasforge.agent.application.directory.AgentDraftDeletionService;
import io.saasforge.agent.application.directory.AgentDraftDeletionService.DeleteDraft;
import io.saasforge.agent.port.metadata.AgentDraftDeletionRepository.DraftDeletionReceipt;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AgentDraftDeletionController.class, properties = {
        "saasforge.auth.token-secret=agent-directory-web-test-secret-with-enough-length",
        "saasforge.auth.token-ttl=30m"})
class AgentDraftDeletionWebMvcTest extends AbstractWebMvcSliceTest {
    private static final String PATH = "/api/v1/agent-definitions/9007199254740993/studio/draft/delete";
    private static final String BODY = """
            {"metadataScope":"TENANT","draftId":"23","expectedVersionNo":"3","reason":"clear","idempotencyKey":"clear-1"}
            """;
    @MockitoBean AgentDraftDeletionService service;

    @Test
    void exactDraftDeletionReturnsAnUncachedReceiptAndRequiresAll() throws Exception {
        long id = 9007199254740993L;
        var receipt = new DraftDeletionReceipt(42L, "clear-1", MetadataScope.TENANT, id, 23L, 4L,
                Instant.parse("2026-12-12T02:13:40Z"));
        when(service.delete(any(), eq(id), eq(new DeleteDraft(MetadataScope.TENANT, 23L, 3, "clear", "clear-1"))))
                .thenReturn(receipt);
        mockMvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, bearer(caller()))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.versionNo").value("4"))
                .andExpect(jsonPath("$.data.draftId").value("23"))
                .andExpect(jsonPath("$.data.definitionId").value(Long.toString(id)));
        verify(authorizationPort).authorize(any(),
                eq(new AuthorizationRequest("agent:definition:delete", "agent:definition", DataScopeType.ALL, 11L)));
    }

    @Test
    void readOnlyLookupIsUncachedAndUsesTheSameDeletePermission() throws Exception {
        long id = 9007199254740993L;
        var receipt = new DraftDeletionReceipt(42L, "clear-1", MetadataScope.TENANT, id, 23L, 4L,
                Instant.parse("2026-12-12T02:13:40Z"));
        when(service.receipt(any(), eq(id), eq(MetadataScope.TENANT), eq("clear-1"))).thenReturn(receipt);
        mockMvc.perform(get(PATH + "/operations/clear-1").param("metadataScope", "TENANT")
                        .header(HttpHeaders.AUTHORIZATION, bearer(caller())))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.definitionId").value(Long.toString(id)))
                .andExpect(jsonPath("$.data.actionId").value("42"))
                .andExpect(jsonPath("$.data.reason").doesNotExist())
                .andExpect(jsonPath("$.data.requestHash").doesNotExist());
        verify(authorizationPort).authorize(any(),
                eq(new AuthorizationRequest("agent:definition:delete", "agent:definition", DataScopeType.ALL, 11L)));
    }

    @Test
    void rejectsClientActorAndNumericRevision() throws Exception {
        for (String request : List.of(BODY.replace("{", "{\"actorId\":\"5\","), BODY.replace("\"3\"", "3"),
                BODY.replace("\"23\"", "23"))) {
            mockMvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, bearer(caller()))
                            .contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    private static SecurityContext caller() {
        return new SecurityContext(new TenantContext(11L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(22L, "platform", "Platform", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(), Set.of("agent:definition:read", "agent:definition:delete"),
                List.of(new SecurityDataScope("agent:definition", DataScopeType.ALL, null)),
                null, Set.of(), Set.of(), "trace-directory", AuthenticationMethod.BEARER);
    }
}
