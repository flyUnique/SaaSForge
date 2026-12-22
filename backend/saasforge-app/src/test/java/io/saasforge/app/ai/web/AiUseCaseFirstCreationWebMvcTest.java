package io.saasforge.app.ai.web;

import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.application.AiUseCaseManagementViews;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AiUseCaseController.class, properties = {
        "saasforge.auth.token-secret=ai-first-create-mvc-secret-long-enough", "saasforge.auth.token-ttl=30m"})
@Import(AiUseCaseFirstCreationWebMvcTest.Boundary.class)
class AiUseCaseFirstCreationWebMvcTest extends AbstractWebMvcSliceTest {
    @Autowired private CreationCapture capture;

    @ParameterizedTest @ValueSource(strings = {"APP", "TENANT"})
    void ordinaryCollectionPostCreatesFirstOwnedDraftWithTrustedActorsAndStringVersions(String scope) throws Exception {
        capture.context.set(null);
        mockMvc.perform(post("/api/v1/ai/use-cases").header(HttpHeaders.AUTHORIZATION, bearer(caller()))
                        .contentType(MediaType.APPLICATION_JSON).content(body(scope)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.useCaseCode").value("first-http"))
                .andExpect(jsonPath("$.data." + (scope.equals("APP") ? "sharedUseCase" : "tenantUseCase") + ".versionNo").value("0"))
                .andExpect(jsonPath("$.data." + (scope.equals("APP") ? "sharedTemplates" : "tenantTemplates") + "[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.data." + (scope.equals("APP") ? "sharedTemplates" : "tenantTemplates") + "[0].versionNo").value("0"));
        assertThat(capture.context.get().appId()).isEqualTo(2L);
        assertThat(capture.context.get().tenantId()).isEqualTo(101L);
        assertThat(capture.context.get().actor().actorId()).isEqualTo(701L);
        assertThat(capture.context.get().sessionId()).isPositive();
        assertThat(capture.command.get().getClass().getMethod("ownerScope").invoke(capture.command.get()).toString()).isEqualTo(scope);
    }

    @Test
    void missingWritePermissionIsRejectedBeforeCreation() throws Exception {
        capture.context.set(null);
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing write"));
        mockMvc.perform(post("/api/v1/ai/use-cases").header(HttpHeaders.AUTHORIZATION, bearer(caller()))
                        .contentType(MediaType.APPLICATION_JSON).content(body("TENANT")))
                .andExpect(status().isForbidden());
        assertThat(capture.context.get()).isNull();
    }

    @Test
    void creationDoesNotPermitApiKeyAuthentication() throws Exception {
        capture.context.set(null);
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(post("/api/v1/ai/use-cases").header(HttpHeaders.AUTHORIZATION, "ApiKey ai-first-key")
                        .contentType(MediaType.APPLICATION_JSON).content(body("TENANT")))
                .andExpect(status().isForbidden());
        assertThat(capture.context.get()).isNull();
    }

    @Test
    void explicitOwnerScopeIsRequired() throws Exception {
        capture.context.set(null);
        mockMvc.perform(post("/api/v1/ai/use-cases").header(HttpHeaders.AUTHORIZATION, bearer(caller()))
                        .contentType(MediaType.APPLICATION_JSON).content(body("TENANT").replace("\"ownerScope\":\"TENANT\",", "")))
                .andExpect(status().isBadRequest());
        assertThat(capture.context.get()).isNull();
    }

    private static SecurityContext caller() {
        return new SecurityContext(new TenantContext(101L, "tenant-a", "ADMIN", "Tenant A", 1L),
                new AppContext(2L, "app-two", "App Two", 1L), new SecurityActor(PrincipalType.SYS_USER, 701L, "Author", "INTERNAL"),
                Set.of(), Set.of("ai:use-case:write"), List.of(new SecurityDataScope("ai:use-case", DataScopeType.ALL, null)),
                null, Set.of(), Set.of(), "create-http", AuthenticationMethod.BEARER);
    }
    private static String body(String scope) {
        return "{\"ownerScope\":\"" + scope + "\",\"useCaseCode\":\"first-http\",\"executionMode\":\"SYNC\","
                + "\"allowRawInput\":false,\"modelProfileCode\":\"registered-model\",\"systemPromptTemplate\":\"System {{name}}\","
                + "\"userPromptTemplate\":\"Input {{name}}\",\"variableSchemaJson\":\"{\\\"type\\\":\\\"object\\\"}\","
                + "\"outputJsonSchema\":\"{\\\"type\\\":\\\"object\\\"}\",\"temperature\":\"0.123456789012345678\",\"maxOutputTokens\":777}";
    }
    static final class CreationCapture {
        private final AtomicReference<SecurityContext> context = new AtomicReference<>();
        private final AtomicReference<Object> command = new AtomicReference<>();
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class Boundary {
        @Bean CreationCapture capture() { return new CreationCapture(); }
        @Bean AiUseCaseManagementApplicationService management(CreationCapture capture) {
            return Mockito.mock(AiUseCaseManagementApplicationService.class, invocation -> {
                if (!invocation.getMethod().getName().equals("create")) return null;
                var context = invocation.<SecurityContext>getArgument(0);
                var command = invocation.getArgument(1);
                capture.context.set(context);
                capture.command.set(command);
                String scope = command.getClass().getMethod("ownerScope").invoke(command).toString();
                var now = Instant.parse("2026-10-08T03:00:00Z");
                var root = new AiUseCaseManagementViews.UseCaseSnapshot("first-http", AiExecutionMode.SYNC, false, null,
                        "registered-model", 1, true, 0L, now, now);
                var prompt = new AiUseCaseManagementViews.TemplateSnapshot(1, "System {{name}}", "Input {{name}}", "{}", "{}",
                        new BigDecimal("0.123456789012345678"), 777, AiPromptTemplate.Status.DRAFT, 0L, now, now);
                return new AiUseCaseManagementViews.UseCaseDetail("first-http", scope.equals("APP") ? root : null,
                        scope.equals("TENANT") ? root : null, scope.equals("APP") ? List.of(prompt) : List.of(),
                        scope.equals("TENANT") ? List.of(prompt) : List.of());
            });
        }
    }
}
