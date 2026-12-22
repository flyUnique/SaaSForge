package io.saasforge.app.ai.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AiUseCaseController.class,
        properties = {
                "saasforge.auth.token-secret=ai-use-case-unavailable-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AiUseCaseUnavailableWebMvcTest extends AbstractWebMvcSliceTest {

    @Test
    void rejectsUnauthenticatedRequestsBeforeCheckingAiRuntimeAvailability() throws Exception {
        mockMvc.perform(get("/api/v1/ai/use-cases"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHORIZED"));
    }

    @Test
    void rejectsMissingPermissionBeforeCheckingAiRuntimeAvailability() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/ai/use-cases")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void aiUseCaseApiRemainsRegisteredWhenAiRuntimeIsUnavailableAfterAuthorizationSucceeds() throws Exception {
        mockMvc.perform(get("/api/v1/ai/use-cases")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("AI_FEATURE_UNAVAILABLE"));
    }
}
