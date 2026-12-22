package io.saasforge.app.ai.web;

import io.saasforge.ai.application.AiInvocationPage;
import io.saasforge.ai.application.AiInvocationAttemptView;
import io.saasforge.ai.application.AiInvocationDebugView;
import io.saasforge.ai.application.AiInvocationQuery;
import io.saasforge.ai.application.AiInvocationQueryService;
import io.saasforge.ai.application.AiInvocationRequestStatus;
import io.saasforge.ai.application.AiInvocationView;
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

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AiInvocationController.class,
        properties = {
                "saasforge.auth.token-secret=ai-invocation-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AiInvocationWebMvcTest extends AbstractWebMvcSliceTest {

    private static final String READ_PERMISSION = "ai:invocation:read";
    private static final String READ_SENSITIVE_PERMISSION = "ai:invocation:read-sensitive";

    @MockitoBean
    private AiInvocationQueryService queryService;

    @Test
    void listsInvocationsWithTrustedContextDefaultPageAndReadPermission() throws Exception {
        when(queryService.list(any())).thenReturn(new AiInvocationPage(List.of(view(null)), 1, 1, 20));

        mockMvc.perform(get("/api/v1/ai/invocations")
                        .header(HttpHeaders.AUTHORIZATION, bearer(readOnlyContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].invocationId").value("5001"))
                .andExpect(jsonPath("$.data.items[0].invocationType").value("STRUCTURED_USE_CASE"))
                .andExpect(jsonPath("$.data.items[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.items[0].attemptCount").value(1))
                .andExpect(jsonPath("$.data.items[0].result").value(nullValue()))
                .andExpect(jsonPath("$.data.pageNo").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.requestPayload").doesNotExist())
                .andExpect(jsonPath("$.data.responsePayload").doesNotExist())
                .andExpect(content().string(not(containsString("digest"))));

        ArgumentCaptor<AiInvocationQuery> queryCaptor = ArgumentCaptor.forClass(AiInvocationQuery.class);
        verify(queryService).list(queryCaptor.capture());
        assertThat(queryCaptor.getValue().context().appId()).isEqualTo(1L);
        assertThat(queryCaptor.getValue().context().tenantId()).isEqualTo(101L);
        assertThat(queryCaptor.getValue().pageNo()).isEqualTo(1);
        assertThat(queryCaptor.getValue().pageSize()).isEqualTo(20);
        assertAuthorization(READ_PERMISSION);
    }

    @Test
    void listsInvocationsWithDiagnosticFilters() throws Exception {
        when(queryService.list(any())).thenReturn(new AiInvocationPage(List.of(), 0, 1, 20));

        mockMvc.perform(get("/api/v1/ai/invocations")
                        .param("invocationType", "AGENT_MODEL_TURN")
                        .param("status", "FAILED")
                        .param("providerCode", "oneapi")
                        .param("modelName", "gpt-5.6")
                        .param("bizType", "AGENT_RUN")
                        .param("bizId", "6001")
                        .param("createdFrom", "2026-09-16T00:00:00Z")
                        .param("createdTo", "2026-09-17T00:00:00Z")
                        .header(HttpHeaders.AUTHORIZATION, bearer(readOnlyContext())))
                .andExpect(status().isOk());

        ArgumentCaptor<AiInvocationQuery> queryCaptor = ArgumentCaptor.forClass(AiInvocationQuery.class);
        verify(queryService).list(queryCaptor.capture());
        assertThat(queryCaptor.getValue().criteria()).satisfies(criteria -> {
            assertThat(criteria.invocationType().name()).isEqualTo("AGENT_MODEL_TURN");
            assertThat(criteria.status().name()).isEqualTo("FAILED");
            assertThat(criteria.providerCode()).isEqualTo("oneapi");
            assertThat(criteria.modelName()).isEqualTo("gpt-5.6");
            assertThat(criteria.bizType()).isEqualTo("AGENT_RUN");
            assertThat(criteria.bizId()).isEqualTo("6001");
        });
    }

    @Test
    void rejectsUnauthenticatedRequestsBeforeRuntimeCall() throws Exception {
        mockMvc.perform(get("/api/v1/ai/invocations"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHORIZED"));

        verifyNoInteractions(queryService);
    }

    @Test
    void rejectsCustomerBearerAndApiKeyBeforeRuntimeCall() throws Exception {
        mockMvc.perform(get("/api/v1/ai/invocations")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customerContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));

        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());

        mockMvc.perform(get("/api/v1/ai/invocations")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey ai-key"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(queryService);
    }

    @Test
    void rejectsMissingReadPermissionBeforeRuntimeCall() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/ai/invocations")
                        .header(HttpHeaders.AUTHORIZATION, bearer(readOnlyContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(queryService);
    }

    @Test
    void getsOrdinaryDetailWithoutSensitiveResultOrNoStoreHeader() throws Exception {
        when(queryService.get(any(), eq(5001L), eq(false))).thenReturn(view(null));

        mockMvc.perform(get("/api/v1/ai/invocations/5001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(readOnlyContext())))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.CACHE_CONTROL))
                .andExpect(jsonPath("$.data.invocationId").value("5001"))
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.result").value(nullValue()))
                .andExpect(jsonPath("$.data.requestPayload").doesNotExist())
                .andExpect(jsonPath("$.data.responsePayload").doesNotExist())
                .andExpect(content().string(not(containsString("digest"))));

        verify(queryService).get(any(), eq(5001L), eq(false));
        assertAuthorization(READ_PERMISSION);
    }

    @Test
    void getsSensitiveDetailWithNoStoreHeaderWhenContextCarriesSensitivePermission() throws Exception {
        when(queryService.get(any(), eq(5001L), eq(true))).thenReturn(view("{\"summary\":\"ok\"}"));

        mockMvc.perform(get("/api/v1/ai/invocations/5001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(sensitiveReadContext())))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.invocationId").value("5001"))
                .andExpect(jsonPath("$.data.result").value("{\"summary\":\"ok\"}"))
                .andExpect(jsonPath("$.data.request").value("{\"systemPrompt\":\"synthetic prompt\"}"));

        verify(queryService).get(any(), eq(5001L), eq(true));
        assertAuthorization(READ_PERMISSION);
    }

    @Test
    void getsSafeDebugSnapshotAndAttemptTimelineWithoutSensitivePermission() throws Exception {
        when(queryService.getDebug(any(), eq(5001L))).thenReturn(new AiInvocationDebugView(
                view(null),
                "{\"messageCount\":1}",
                List.of(new AiInvocationAttemptView(
                        5101L, 1, "SUCCEEDED", "provider-1", null, "{}",
                        Instant.parse("2026-08-25T09:00:00Z"),
                        Instant.parse("2026-08-25T09:01:00Z"), 60000L
                ))
        ));

        mockMvc.perform(get("/api/v1/ai/invocations/5001/debug")
                        .header(HttpHeaders.AUTHORIZATION, bearer(readOnlyContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.invocation.invocationId").value("5001"))
                .andExpect(jsonPath("$.data.contextSnapshotPayload").value("{\"messageCount\":1}"))
                .andExpect(jsonPath("$.data.attempts[0].attemptId").value("5101"))
                .andExpect(jsonPath("$.data.attempts[0].durationMillis").value("60000"))
                .andExpect(jsonPath("$.data.invocation.responsePayload").doesNotExist());

        verify(queryService).getDebug(any(), eq(5001L));
        assertAuthorization(READ_PERMISSION);
    }

    private void assertAuthorization(String permissionCode) {
        assertAuthorization(permissionCode, "ai:invocation");
    }

    private void assertAuthorization(String permissionCode, String resourceCode) {
        ArgumentCaptor<AuthorizationRequest> captor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), captor.capture());
        AuthorizationRequest request = captor.getAllValues().getLast();
        assertThat(request.permissionCode()).isEqualTo(permissionCode);
        assertThat(request.resourceCode()).isEqualTo(resourceCode);
        assertThat(request.requiredScope()).isEqualTo(DataScopeType.ALL);
        assertThat(request.resourceTenantId()).isEqualTo(101L);
    }

    private static AiInvocationView view(String result) {
        return new AiInvocationView(
                5001L,
                "STRUCTURED_USE_CASE",
                "document-summary",
                "kyc",
                "100",
                3,
                "oneapi",
                "qwen-plus",
                7001L,
                "provider-1",
                null,
                "{\"summary\":\"safe\"}",
                result,
                result == null ? null : "{\"systemPrompt\":\"synthetic prompt\"}",
                AiInvocationRequestStatus.AVAILABLE,
                "SUCCEEDED",
                1,
                null,
                null,
                Instant.parse("2026-08-25T09:00:30Z"),
                Instant.parse("2026-08-25T10:00:00Z"),
                Instant.parse("2026-08-25T09:00:00Z"),
                Instant.parse("2026-08-25T09:01:00Z"),
                Instant.parse("2026-08-25T09:01:00Z")
        );
    }

    private static SecurityContext readOnlyContext() {
        return sysUserContext(Set.of(READ_PERMISSION));
    }

    private static SecurityContext sensitiveReadContext() {
        return sysUserContext(Set.of(READ_PERMISSION, READ_SENSITIVE_PERMISSION));
    }

    private static SecurityContext sysUserContext(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(101L, "tenant-101", "TCSP", "Tenant 101", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "AI operator", "INTERNAL"),
                Set.of("OPS"),
                permissions,
                List.of(new SecurityDataScope("ai:invocation", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-ai-web",
                AuthenticationMethod.BEARER
        );
    }
}
