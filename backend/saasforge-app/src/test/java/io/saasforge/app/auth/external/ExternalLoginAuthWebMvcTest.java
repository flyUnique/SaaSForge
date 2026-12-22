package io.saasforge.app.auth.external;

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

import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ExternalLoginController.class, properties = "saasforge.auth.token-secret=external-login-mvc-signing-key-long-enough")
class ExternalLoginAuthWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean ExternalLoginProviderRegistry providers;
    @MockitoBean AppClientResolver clients;
    @MockitoBean ExternalLoginProvider login;
    private final AppClientContext client = new AppClientContext(new AppContext(1L, "platform", "Platform", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB);

    @BeforeEach
    void provider() {
        when(clients.resolve(any(), any(Set.class), any())).thenReturn(client);
        when(providers.require("test-sso")).thenReturn(login);
        when(login.code()).thenReturn("test-sso");
        when(login.displayName()).thenReturn("通用单点登录");
        when(login.available(client)).thenReturn(true);
        when(login.acceptsOrigin(client, "https://web.example.test")).thenReturn(true);
        when(login.callbackQueryParameters()).thenReturn(Set.of("access_token", "state"));
    }

    @Test
    void startsAnyRegisteredProviderThroughTheGenericRoute() throws Exception {
        when(login.start(eq(client), eq("b".repeat(64))))
                .thenReturn(new ExternalLoginStart(URI.create("https://sso.example.test/authorize"), Instant.parse("2026-10-14T00:10:00Z")));
        mockMvc.perform(post("/api/v1/auth/external/test-sso/start")
                        .header("Origin", "https://web.example.test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientCode\":\"platform-admin-web\",\"challengeDigest\":\"" + "b".repeat(64) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.authorizationUri").value("https://sso.example.test/authorize"));
    }

    @Test
    void callbackAllowsOnlyProviderDeclaredParameters() throws Exception {
        when(login.callback(eq("a".repeat(43)), eq(Map.of("access_token", "synthetic-provider-token", "state", "synthetic-state"))))
                .thenReturn(URI.create("https://web.example.test/login/external/test-sso/callback?code=" + "c".repeat(43)));
        mockMvc.perform(get("/api/v1/auth/external/test-sso/callback/" + "a".repeat(43))
                        .queryParam("access_token", "synthetic-provider-token")
                        .queryParam("state", "synthetic-state"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Cache-Control", "no-store"));
        mockMvc.perform(get("/api/v1/auth/external/test-sso/callback/" + "a".repeat(43))
                        .queryParam("access_token", "synthetic-provider-token")
                        .queryParam("unexpected", "value"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsUnavailableProviderBeforeCallingItsFlow() throws Exception {
        when(login.available(client)).thenReturn(false);
        mockMvc.perform(post("/api/v1/auth/external/test-sso/start")
                        .header("Origin", "https://web.example.test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientCode\":\"platform-admin-web\",\"challengeDigest\":\"" + "b".repeat(64) + "\"}"))
                .andExpect(status().isUnauthorized());
        verify(login, never()).start(any(), any());
    }
}
