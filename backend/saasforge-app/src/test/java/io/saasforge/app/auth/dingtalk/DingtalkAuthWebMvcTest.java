package io.saasforge.app.auth.dingtalk;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@WebMvcTest(controllers = DingtalkAuthController.class, properties = "saasforge.auth.token-secret=dingtalk-mvc-native-signing-key-long-enough")
class DingtalkAuthWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean DingtalkLoginApplicationService login;
    @MockitoBean AppClientResolver clients;
    @MockitoBean DingtalkSsoPolicyRegistry policies;
    private final AppClientContext client = new AppClientContext(new AppContext(1L, "platform", "Platform", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB);
    @BeforeEach void policy() {
        when(clients.resolve(any(), any(java.util.Set.class), any())).thenReturn(client);
        when(policies.require(client)).thenReturn(DingtalkSsoTokenDecoderTest.policy(new DirectorySourceKey("employees", "company-a")));
    }
    @Test void publiclyStartsOnlyRegisteredBrowserOriginAndRejectsScopeOverrides() throws Exception {
        when(login.start(eq(client), eq("b".repeat(64)))).thenReturn(new StartedExternalLogin(URI.create("https://sso.example.test/scan"), Instant.parse("2026-10-14T00:10:00Z")));
        mockMvc.perform(post("/api/v1/auth/dingtalk/start").header("Origin", "https://web.example.test").contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientCode\":\"platform-admin-web\",\"challengeDigest\":\"" + "b".repeat(64) + "\"}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.scanUri").value("https://sso.example.test/scan"));
    }
    @Test void refusesMissingOriginUnknownFieldsAndReturnUrl() throws Exception {
        mockMvc.perform(post("/api/v1/auth/dingtalk/start").contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientCode\":\"platform-admin-web\",\"challengeDigest\":\"" + "b".repeat(64) + "\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/dingtalk/start").header("Origin", "https://web.example.test").contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientCode\":\"platform-admin-web\",\"challengeDigest\":\"" + "b".repeat(64) + "\",\"returnUrl\":\"https://other.example.test\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/auth/dingtalk/exchange").header("Origin", "https://other.example.test").contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientCode\":\"platform-admin-web\",\"code\":\"" + "c".repeat(43) + "\",\"verifier\":\"" + "v".repeat(43) + "\"}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(login);
    }
    @Test void callbackRedirectsOnlyOneTimeCodeWithPrivateHeaders() throws Exception {
        when(login.callback("a".repeat(43), "synthetic-company-token")).thenReturn(URI.create("https://web.example.test/login/dingtalk/callback?code=" + "c".repeat(43)));
        mockMvc.perform(get("/api/v1/auth/dingtalk/callback/" + "a".repeat(43)).queryParam("access_token", "synthetic-company-token"))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location", "https://web.example.test/login/dingtalk/callback?code=" + "c".repeat(43)))
                .andExpect(header().string("Referrer-Policy", "no-referrer")).andExpect(header().string("Cache-Control", "no-store"));
    }
    @Test void callbackIgnoresCompanyRefreshTokenAndTokenPrefix() throws Exception {
        String attemptCode = "a".repeat(43);
        String frontend = "https://web.example.test/login/dingtalk/callback?code=" + "c".repeat(43);
        when(login.callback(attemptCode, "synthetic-company-token")).thenReturn(URI.create(frontend));
        mockMvc.perform(get("/api/v1/auth/dingtalk/callback/" + attemptCode)
                .queryParam("access_token", "synthetic-company-token")
                .queryParam("refresh_token", "synthetic-company-refresh-token")
                .queryParam("token_prefix", "dd"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", frontend))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
        verify(login).callback(attemptCode, "synthetic-company-token");
    }
    @Test void callbackStillRejectsDuplicateParametersAndScopeOverrides() throws Exception {
        for (String parameter : List.of("access_token", "refresh_token", "token_prefix", "userId", "tenantId",
                "appId", "roles", "clientCode", "returnUrl", "unknown")) {
            mockMvc.perform(get("/api/v1/auth/dingtalk/callback/" + "a".repeat(43))
                    .queryParam("access_token", "synthetic-company-token")
                    .queryParam("refresh_token", "synthetic-company-refresh-token")
                    .queryParam("token_prefix", "dd")
                    .queryParam(parameter, "unexpected-value"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        }
        verifyNoInteractions(login);
    }
    @Test void companyCallbackParametersRemainUnsupportedOnStartAndExchange() throws Exception {
        for (String endpoint : List.of("start", "exchange")) {
            mockMvc.perform(post("/api/v1/auth/dingtalk/" + endpoint)
                    .header("Origin", "https://web.example.test")
                    .queryParam("access_token", "synthetic-company-token")
                    .queryParam("refresh_token", "synthetic-company-refresh-token")
                    .queryParam("token_prefix", "dd")
                    .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(login);
    }
}
