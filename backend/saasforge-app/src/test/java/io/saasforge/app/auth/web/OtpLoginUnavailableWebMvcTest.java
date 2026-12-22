package io.saasforge.app.auth.web;

import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AuthController.class,
        properties = {
                "saasforge.auth.token-secret=otp-unavailable-token-secret-with-at-least-32-bytes",
                "saasforge.auth.token-ttl=30m"
        }
)
class OtpLoginUnavailableWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private AppClientResolver appClientResolver;

    @BeforeEach
    void resolvesClientForAvailabilityChecks() {
        when(appClientResolver.resolve(any(), anySet(), nullable(String.class))).thenReturn(new AppClientContext(
                new AppContext(1L, "app-one", "App One", 0L),
                "platform-admin-web",
                RefreshClientType.ADMIN_WEB
        ));
    }

    @Test
    void adminOtpLoginEndpointsReportUnavailableFeature() throws Exception {
        assertUnavailable("/api/v1/auth/login-verifications", """
                {"account":"admin@example.com","channel":"EMAIL","clientCode":"platform-admin-web"}
                """);
        assertUnavailable("/api/v1/auth/otp-login", """
                {"loginAttemptToken":"attempt-token","code":"123456","clientCode":"platform-admin-web"}
                """);
    }

    private void assertUnavailable(String path, String body) throws Exception {
        mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("OTP_LOGIN_UNAVAILABLE"));
    }
}
