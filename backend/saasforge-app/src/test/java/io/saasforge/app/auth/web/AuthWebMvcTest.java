package io.saasforge.app.auth.web;

import io.saasforge.app.auth.otp.AdminOtpLoginResult;
import io.saasforge.app.auth.otp.OtpLoginApplicationService;
import io.saasforge.app.auth.otp.OtpLoginVerificationResult;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.client.AppClientResolutionException;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.auth.external.ExternalLoginProvider;
import io.saasforge.app.auth.external.ExternalLoginProviderRegistry;
import io.saasforge.app.auth.token.IssuedAuthToken;
import io.saasforge.app.auth.token.TenantSelectionClaims;
import io.saasforge.app.auth.token.TenantSelectionTokenService;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.PublicApi;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.IssuedRefreshSession;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.application.RefreshSessionTtlPolicy;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshToken;
import io.saasforge.authsession.domain.RefreshTokenStatus;
import io.saasforge.authsession.port.RefreshSessionRepository;
import io.saasforge.authsession.port.RefreshTokenBundle;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.AuthenticateApiKeyCommand;
import io.saasforge.iam.application.AuthenticatedIamIdentity;
import io.saasforge.iam.application.ChangeOwnPasswordCommand;
import io.saasforge.iam.application.IamTenantAccessDeniedException;
import io.saasforge.iam.application.LoginCommand;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AuthController.class,
        properties = {
                "saasforge.auth.token-secret=web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m",
                "saasforge.web.time-zone=Asia/Shanghai",
                "saasforge.web.datetime-format=yyyy-MM-dd HH:mm:ss"
        }
)
class AuthWebMvcTest extends AbstractWebMvcSliceTest {

    private static final String CLIENT_TENANT_HEADER = "X-" + "Tenant-Id";
    private static final Set<RefreshClientType> SYS_USER_WEB_CLIENT_TYPES = Set.of(
            RefreshClientType.ADMIN_WEB,
            RefreshClientType.BUSINESS_WEB
    );

    @Autowired
    private TenantSelectionTokenService selectionTokenService;

    @Autowired
    private RefreshSessionService refreshSessionService;

    @MockitoBean
    private OtpLoginApplicationService otpLoginApplicationService;

    @MockitoBean
    private ExternalLoginProviderRegistry externalLoginProviders;

    @MockitoBean
    private AppClientResolver appClientResolver;

    @BeforeEach
    void resolveExplicitTestAdminClient() {
        when(authenticationService.availableTenants(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(singleTenantIdentity().tenants());
        when(appClientResolver.resolve(any(), eq(SYS_USER_WEB_CLIENT_TYPES), any())).thenReturn(new AppClientContext(
                new AppContext(1L, "app-one", "App One", 0L),
                "platform-admin-web",
                RefreshClientType.ADMIN_WEB
        ));
        when(appClientResolver.resolve(any(), eq(Set.of(RefreshClientType.values())), any()))
                .thenAnswer(invocation -> appClientResolver.resolve(
                        invocation.getArgument(0), SYS_USER_WEB_CLIENT_TYPES, invocation.getArgument(2)
                ));
    }

    @Test
    void bootstrapReturnsResolvedSecondaryAppClientWithoutAuthentication() throws Exception {
        AppContext secondaryApp = new AppContext(2L, "app-b", "Secondary App", 0L);
        when(appClientResolver.resolve(
                eq("app-b-web"), nullable(RefreshClientType.class), eq("https://app-b.example.com")
        )).thenReturn(new AppClientContext(
                secondaryApp,
                "app-b-web",
                RefreshClientType.BUSINESS_WEB
        ));

        mockMvc.perform(get("/api/v1/auth/bootstrap")
                        .param("clientCode", "app-b-web")
                        .header("Origin", "https://app-b.example.com"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.externalLoginProviders").isArray())
                .andExpect(jsonPath("$.data.externalLoginProviders").isEmpty())
                .andExpect(jsonPath("$.data.app.appId").value("2"))
                .andExpect(jsonPath("$.data.app.appCode").value("app-b"))
                .andExpect(jsonPath("$.data.app.appName").value("Secondary App"))
                .andExpect(jsonPath("$.data.app.appVersion").doesNotExist())
                .andExpect(jsonPath("$.data.client.clientCode").value("app-b-web"))
                .andExpect(jsonPath("$.data.client.clientType").value("BUSINESS_WEB"))
                .andExpect(jsonPath("$.data.config").isMap())
                .andExpect(jsonPath("$.data.config").isEmpty());
    }

    @Test
    void bootstrapAdvertisesOnlyPublicConfiguredProviderFields() throws Exception {
        var client = new AppClientContext(new AppContext(2L, "app-b", "Secondary App", 0L), "app-b-web", RefreshClientType.BUSINESS_WEB);
        when(appClientResolver.resolve(eq("app-b-web"), nullable(RefreshClientType.class), any())).thenReturn(client);
        var provider = org.mockito.Mockito.mock(ExternalLoginProvider.class);
        when(provider.code()).thenReturn("test-sso");
        when(provider.displayName()).thenReturn("通用单点登录");
        when(externalLoginProviders.available(client)).thenReturn(List.of(provider));
        mockMvc.perform(get("/api/v1/auth/bootstrap").param("clientCode", "app-b-web"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.externalLoginProviders[0].code").value("test-sso"))
                .andExpect(jsonPath("$.data.externalLoginProviders[0].displayName").value("通用单点登录"))
                .andExpect(jsonPath("$.data.externalLoginProviders[0].authorizationUri").doesNotExist())
                .andExpect(jsonPath("$.data.externalLoginProviders[0].hmacKeyBase64").doesNotExist());
    }

    @Test
    void bootstrapUsesRefererOriginWhenOriginHeaderIsAbsent() throws Exception {
        AppContext secondaryApp = new AppContext(2L, "app-b", "Secondary App", 0L);
        when(appClientResolver.resolve(
                eq("app-b-web"), nullable(RefreshClientType.class), eq("https://app.app-b.com")
        )).thenReturn(new AppClientContext(
                secondaryApp,
                "app-b-web",
                RefreshClientType.BUSINESS_WEB
        ));

        mockMvc.perform(get("/api/v1/auth/bootstrap")
                        .param("clientCode", "app-b-web")
                        .header("Referer", "https://app.app-b.com/login?from=home"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.app.appCode").value("app-b"))
                .andExpect(jsonPath("$.data.client.clientCode").value("app-b-web"));
    }

    @Test
    void bootstrapRequiresExplicitClientCodeWithoutLegacyFallback() throws Exception {
        when(appClientResolver.resolve(isNull(), (RefreshClientType) isNull(), isNull()))
                .thenThrow(AppClientResolutionException.required());

        mockMvc.perform(get("/api/v1/auth/bootstrap"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_CLIENT_REQUIRED"));
    }

    @Test
    void bootstrapReturnsOnlyTheResolverPublicConfig() throws Exception {
        AppContext secondaryApp = new AppContext(2L, "app-b", "Secondary App", 0L);
        when(appClientResolver.resolve(eq("app-b-web"), nullable(RefreshClientType.class), isNull()))
                .thenReturn(new AppClientContext(
                        secondaryApp,
                        "app-b-web",
                        RefreshClientType.BUSINESS_WEB,
                        Map.of("brandColor", "#1e40af", "selfRegistration", true)
                ));

        mockMvc.perform(get("/api/v1/auth/bootstrap").param("clientCode", "app-b-web"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.config.brandColor").value("#1e40af"))
                .andExpect(jsonPath("$.data.config.selfRegistration").value(true))
                .andExpect(jsonPath("$.data.config.apiKey").doesNotExist())
                .andExpect(jsonPath("$.data.config.nested").doesNotExist());
    }

    @Test
    void bootstrapRejectsDeniedBrowserOrigin() throws Exception {
        when(appClientResolver.resolve(
                eq("app-b-web"), nullable(RefreshClientType.class), eq("https://denied.example.com")
        )).thenThrow(AppClientResolutionException.originDenied());

        mockMvc.perform(get("/api/v1/auth/bootstrap")
                        .param("clientCode", "app-b-web")
                        .header("Origin", "https://denied.example.com"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_CLIENT_ORIGIN_DENIED"));
    }

    @Test
    void explicitSecondaryAppClientUsesResolvedAppForCredentialLogin() throws Exception {
        AppContext secondaryApp = new AppContext(2L, "app-b", "Secondary App", 0L);
        SecurityContext secondaryAppContext = new SecurityContext(
                securityContext().tenantContext(),
                secondaryApp,
                securityContext().actor(),
                securityContext().roleCodes(),
                securityContext().permissionCodes(),
                securityContext().dataScopes(),
                securityContext().primaryOrgId(),
                securityContext().orgIds(),
                securityContext().positionIds(),
                securityContext().traceId()
        );
        when(appClientResolver.resolve(eq("app-b-admin-web"), eq(SYS_USER_WEB_CLIENT_TYPES), any()))
                .thenReturn(new AppClientContext(
                        secondaryApp,
                        "app-b-admin-web",
                        RefreshClientType.ADMIN_WEB
                ));
        when(authenticationService.authenticateCredentials(any(), eq(2L))).thenReturn(singleTenantIdentity());
        when(authenticationService.createSecurityContext(1001L, 1L, secondaryApp)).thenReturn(secondaryAppContext);

        String response = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "admin",
                                  "password": "secret",
                                  "clientCode": "app-b-admin-web"
                                }
                                """))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        verify(authenticationService).authenticateCredentials(new LoginCommand("admin", "secret"), 2L);
        verify(authenticationService).createSecurityContext(1001L, 1L, secondaryApp);
        String accessToken = objectMapper.readTree(response).path("data").path("accessToken").asText();
        assertThat(tokenService.parse(accessToken).appId()).isEqualTo(2L);
        assertThat(tokenService.parse(accessToken).appCode()).isEqualTo("app-b");
    }

    @Test
    void loginAcceptsExplicitSecondaryAppBusinessWebClient() throws Exception {
        AppContext secondaryApp = secondaryAppApp();
        when(appClientResolver.resolve(
                eq("app-b-web"),
                eq(SYS_USER_WEB_CLIENT_TYPES),
                eq("http://localhost:5175")
        )).thenReturn(new AppClientContext(
                secondaryApp,
                "app-b-web",
                RefreshClientType.BUSINESS_WEB
        ));
        when(authenticationService.authenticateCredentials(any(), eq(2L))).thenReturn(singleTenantIdentity());
        when(authenticationService.createSecurityContext(eq(1001L), eq(1L), eq(secondaryApp)))
                .thenReturn(secondaryAppSecurityContext());

        mockMvc.perform(post("/api/v1/auth/login")
                        .header("Origin", "http://localhost:5175")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "second-app-admin",
                                  "password": "Admin@123456",
                                  "clientCode": "app-b-web"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("AUTHENTICATED"))
                .andExpect(jsonPath("$.data.accessToken").isString());
    }

    @Test
    void loginRejectsMissingClientCode() throws Exception {
        when(appClientResolver.resolve(isNull(), eq(SYS_USER_WEB_CLIENT_TYPES), isNull()))
                .thenThrow(AppClientResolutionException.required());

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "admin",
                                  "password": "Admin@123456"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_CLIENT_REQUIRED"));
    }

    @Test
    void loginRejectsClientWhenBrowserOriginIsDenied() throws Exception {
        when(appClientResolver.resolve(
                eq("platform-admin-web"), eq(SYS_USER_WEB_CLIENT_TYPES), eq("https://denied.example.com")
        )).thenThrow(AppClientResolutionException.originDenied());

        mockMvc.perform(post("/api/v1/auth/login")
                        .header("Origin", "https://denied.example.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "admin",
                                  "password": "secret",
                                  "clientCode": "platform-admin-web"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_CLIENT_ORIGIN_DENIED"));
    }

    @Test
    void publicAdminLoginVerificationReturnsAttemptToken() throws Exception {
        when(otpLoginApplicationService.startAdminLoginVerification(any())).thenReturn(
                new OtpLoginVerificationResult(
                        "signed-attempt-token",
                        "a***@example.com",
                        Instant.parse("2026-07-30T00:05:00Z"),
                        true
                )
        );

        mockMvc.perform(post("/api/v1/auth/login-verifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "admin@example.com",
                                  "channel": "EMAIL",
                                  "deviceId": "browser-1"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loginAttemptToken").isNotEmpty())
                .andExpect(jsonPath("$.data.recipientMask").exists())
                .andExpect(jsonPath("$.data.loginAllowed").doesNotExist())
                .andExpect(jsonPath("$.data.challengeId").doesNotExist());
    }

    @Test
    void publicAdminOtpLoginIssuesTokenAfterVerification() throws Exception {
        when(otpLoginApplicationService.completeAdminOtpLogin(any())).thenReturn(
                AdminOtpLoginResult.authenticated(
                        new IssuedAuthToken("Bearer", "otp-access-token", Instant.parse("2026-07-30T00:05:00Z")),
                        new IssuedRefreshSession(
                                1001L,
                                "otp-refresh-token",
                                Instant.parse("2026-08-30T00:05:00Z"),
                                securityContext()
                        )
                )
        );

        mockMvc.perform(post("/api/v1/auth/otp-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "loginAttemptToken": "signed-attempt-token",
                                  "code": "123456"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty());
    }

    @Test
    void loginReturnsBearerTokenAndAuthenticatedMeUsesIt() throws Exception {
        when(authenticationService.authenticateCredentials(any(), eq(1L))).thenReturn(singleTenantIdentity());
        when(authenticationService.createSecurityContext(eq(1001L), eq(1L), any(AppContext.class))).thenReturn(securityContext());

        String token = mockMvc.perform(post("/api/v1/auth/login")
                        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "admin",
                                  "password": "secret"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.status").value("AUTHENTICATED"))
                .andExpect(jsonPath("$.traceId").value("4bf92f3577b34da6a3ce929d0e0e4736"))
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.accessToken", not("")))
                .andExpect(jsonPath("$.data.tenant").doesNotExist())
                .andExpect(jsonPath("$.data.app").doesNotExist())
                .andExpect(jsonPath("$.data.principal").doesNotExist())
                .andExpect(jsonPath("$.data.roleCodes").doesNotExist())
                .andExpect(jsonPath("$.data.permissionCodes").doesNotExist())
                .andExpect(jsonPath("$.data.primaryOrgId").doesNotExist())
                .andExpect(jsonPath("$.data.orgIds").doesNotExist())
                .andExpect(jsonPath("$.data.positionIds").doesNotExist())
                .andExpect(jsonPath("$.data.traceId").doesNotExist())
                .andExpect(jsonPath("$.data.authMethod").doesNotExist())
                .andReturn()
                .getResponse()
                .getContentAsString()
                .replaceAll(".*\\\"accessToken\\\":\\\"([^\\\"]+)\\\".*", "$1");

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.tenant.tenantId").value("1"))
                .andExpect(jsonPath("$.data.principal.principalId").value("1001"))
                .andExpect(jsonPath("$.data.principal.userType").value("INTERNAL"))
                .andExpect(jsonPath("$.data.roleCodes[0]").value("ADMIN"))
                .andExpect(jsonPath("$.data.permissionCodes[0]").value("order:read"))
                .andExpect(jsonPath("$.data.dataScopes[0].resourceCode").value("order:order"))
                .andExpect(jsonPath("$.data.dataScopes[0].scopeType").value("ALL"));
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 2L})
    void currentIdentityReturnsFreshTrustedDataScopesForTheTokenApp(long appId) throws Exception {
        AppContext app = new AppContext(appId, "app-" + appId, "App " + appId, 0L);
        String token = accessToken(scopedSecurityContext(app,
                List.of(new SecurityDataScope("stale:resource", DataScopeType.ALL, null)),
                AuthenticationMethod.BEARER));
        String bindingId = appId == 1L ? "9007199254740993" : "9007199254740995";
        SecurityContext current = scopedSecurityContext(app, List.of(
                new SecurityDataScope("agent:evaluation", DataScopeType.ALL, null),
                new SecurityDataScope("agent:approval", DataScopeType.ASSIGNED, bindingId)
        ), AuthenticationMethod.BEARER);
        when(authenticationService.createSecurityContext(eq(1001L), eq(1L),
                argThat(value -> value.appId().equals(appId)))).thenReturn(current);

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + token)
                        .header("X-App-Id", "99")
                        .param("tenantId", "99")
                        .param("dataScopes[0].scopeType", "ALL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.app.appId").value(Long.toString(appId)))
                .andExpect(jsonPath("$.data.tenant.tenantId").value("1"))
                .andExpect(jsonPath("$.data.authMethod").value("BEARER"))
                .andExpect(jsonPath("$.data.dataScopes.length()").value(2))
                .andExpect(jsonPath("$.data.dataScopes[0].resourceCode").value("agent:evaluation"))
                .andExpect(jsonPath("$.data.dataScopes[0].scopeType").value("ALL"))
                .andExpect(jsonPath("$.data.dataScopes[1].resourceCode").value("agent:approval"))
                .andExpect(jsonPath("$.data.dataScopes[1].scopeType").value("ASSIGNED"))
                .andExpect(jsonPath("$.data.dataScopes[1].bindingId").isString())
                .andExpect(jsonPath("$.data.dataScopes[1].bindingId").value(bindingId));
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 2L})
    void currentIdentityPreservesNarrowApiKeyDataScopesForTheAuthenticatedApp(long appId) throws Exception {
        AppContext app = new AppContext(appId, "app-" + appId, "App " + appId, 0L);
        String bindingId = appId == 1L ? "9007199254740993" : "9007199254740995";
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(scopedSecurityContext(app,
                List.of(new SecurityDataScope("agent:evaluation", DataScopeType.DEPARTMENT, bindingId)),
                AuthenticationMethod.API_KEY));

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "ApiKey lex_scoped_key")
                        .header("X-App-Id", "99")
                        .param("dataScopes[0].scopeType", "ALL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.app.appId").value(Long.toString(appId)))
                .andExpect(jsonPath("$.data.authMethod").value("API_KEY"))
                .andExpect(jsonPath("$.data.dataScopes.length()").value(1))
                .andExpect(jsonPath("$.data.dataScopes[0].resourceCode").value("agent:evaluation"))
                .andExpect(jsonPath("$.data.dataScopes[0].scopeType").value("DEPARTMENT"))
                .andExpect(jsonPath("$.data.dataScopes[0].bindingId").isString())
                .andExpect(jsonPath("$.data.dataScopes[0].bindingId").value(bindingId));
    }

    @Test
    void loginIssuesAccessAndRefreshTokenSession() throws Exception {
        when(authenticationService.authenticateCredentials(any(), eq(1L))).thenReturn(singleTenantIdentity());
        when(authenticationService.createSecurityContext(eq(1001L), eq(1L), any(AppContext.class))).thenReturn(securityContext());

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "admin",
                                  "password": "secret"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("AUTHENTICATED"))
                .andExpect(jsonPath("$.data.sessionId").isString())
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.accessTokenExpiresAt").isString())
                .andExpect(jsonPath("$.data.expiresAt").doesNotExist())
                .andExpect(jsonPath("$.data.selectionTokenExpiresAt").doesNotExist())
                .andExpect(jsonPath("$.data.refreshToken").isString())
                .andExpect(jsonPath("$.data.refreshTokenExpiresAt").isString());
    }

    @Test
    void webResponseSerializesInstantWithConfiguredTimeZoneAndFormat() throws Exception {
        when(authenticationService.authenticateCredentials(any(), eq(1L))).thenReturn(singleTenantIdentity());
        when(authenticationService.createSecurityContext(eq(1001L), eq(1L), any(AppContext.class))).thenReturn(securityContext());

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "admin",
                                  "password": "secret"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessTokenExpiresAt").value("2026-07-07 08:30:00"));
    }

    @Test
    void explicitSaaSForgeClientLoginUsesResolvedSaaSForgeApp() throws Exception {
        when(authenticationService.authenticateCredentials(any(), eq(1L))).thenReturn(singleTenantIdentity());
        when(authenticationService.createSecurityContext(eq(1001L), eq(1L), any(AppContext.class))).thenReturn(securityContext());

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "admin",
                                  "password": "secret",
                                  "clientCode": "platform-admin-web"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(authenticationService).authenticateCredentials(new LoginCommand(
                "admin",
                "secret"
        ), 1L);
        verify(authenticationService).createSecurityContext(1001L, 1L, new AppContext(1L, "app-one", "App One", 0L));
    }

    @Test
    void multiTenantLoginReturnsSelectionTokenWithoutAccessToken() throws Exception {
        when(authenticationService.authenticateCredentials(any(), eq(1L))).thenReturn(multiTenantIdentity());
        when(authenticationService.availableTenants(1001L, 1L)).thenReturn(multiTenantIdentity().tenants());

        String response = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "admin",
                                  "password": "secret"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("TENANT_SELECTION_REQUIRED"))
                .andExpect(jsonPath("$.data.selectionToken", not("")))
                .andExpect(jsonPath("$.data.selectionTokenExpiresAt").isString())
                .andExpect(jsonPath("$.data.expiresAt").doesNotExist())
                .andExpect(jsonPath("$.data.accessTokenExpiresAt").doesNotExist())
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())
                .andExpect(jsonPath("$.data.tenants[0].tenantId").value("1"))
                .andExpect(jsonPath("$.data.tenants[1].tenantId").value("2"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String selectionToken = objectMapper.readTree(response).path("data").path("selectionToken").asText();
        assertThat(selectionTokenService.parse(selectionToken)).isEqualTo(new TenantSelectionClaims(
                1001L, 1L, "app-one", "platform-admin-web", Set.of(1L, 2L), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication(), null
        ));
    }

    @Test
    void completesTenantSelectionAndRevalidatesMembership() throws Exception {
        String selectionToken = selectionTokenService.issue(new TenantSelectionClaims(
                1001L, 1L, "app-one", "platform-admin-web", Set.of(1L, 2L), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication(), null
        )).selectionToken();
        when(authenticationService.createSecurityContext(eq(1001L), eq(2L), any(AppContext.class)))
                .thenReturn(channelSecurityContext());

        mockMvc.perform(post("/api/v1/auth/tenant-selection")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "selectionToken": "%s",
                                  "tenantId": "2",
                                  "clientCode": "platform-admin-web"
                                }
                                """.formatted(selectionToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("AUTHENTICATED"))
                .andExpect(jsonPath("$.data.accessToken", not("")))
                .andExpect(jsonPath("$.data.selectionToken").doesNotExist())
                .andExpect(jsonPath("$.data.tenant").doesNotExist())
                .andExpect(jsonPath("$.data.principal").doesNotExist());

        verify(authenticationService).createSecurityContext(1001L, 2L, new AppContext(1L, "app-one", "App One", 0L));
    }

    @Test
    void tenantSelectionDeniesMembershipRemovedAfterLogin() throws Exception {
        String selectionToken = selectionTokenService.issue(new TenantSelectionClaims(
                1001L, 1L, "app-one", "platform-admin-web", Set.of(1L, 2L), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication(), null
        )).selectionToken();
        when(authenticationService.createSecurityContext(eq(1001L), eq(2L), any(AppContext.class)))
                .thenThrow(new IamTenantAccessDeniedException());

        mockMvc.perform(post("/api/v1/auth/tenant-selection")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "selectionToken": "%s",
                                  "tenantId": "2",
                                  "clientCode": "platform-admin-web"
                                }
                                """.formatted(selectionToken)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_TENANT_DENIED"));
    }

    @Test
    void tenantSelectionRejectsClientThatDoesNotMatchTokenClaims() throws Exception {
        String selectionToken = selectionTokenService.issue(new TenantSelectionClaims(
                1001L, 2L, "app-b", "app-b-admin-web", Set.of(1L, 2L), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication(), null
        )).selectionToken();

        mockMvc.perform(post("/api/v1/auth/tenant-selection")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "selectionToken": "%s",
                                  "tenantId": "2",
                                  "clientCode": "platform-admin-web"
                                }
                                """.formatted(selectionToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_CLIENT_MISMATCH"));
    }

    @Test
    void tenantSelectionRejectsMissingClientCodeForSecondaryAppToken() throws Exception {
        String selectionToken = selectionTokenService.issue(new TenantSelectionClaims(
                9001L, 2L, "app-b", "app-b-web", Set.of(1L), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication(), null
        )).selectionToken();
        when(appClientResolver.resolve(
                isNull(),
                eq(SYS_USER_WEB_CLIENT_TYPES),
                isNull()
        )).thenThrow(AppClientResolutionException.required());

        mockMvc.perform(post("/api/v1/auth/tenant-selection")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "selectionToken": "%s",
                                  "tenantId": "1"
                                }
                                """.formatted(selectionToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_CLIENT_REQUIRED"));
    }

    @Test
    void listsAvailableTenantsForTheCurrentTokenApp() throws Exception {
        AppContext secondaryApp = new AppContext(2L, "app-b", "Secondary App", 0L);
        SecurityContext secondaryAppContext = new SecurityContext(
                securityContext().tenantContext(),
                secondaryApp,
                securityContext().actor(),
                securityContext().roleCodes(),
                securityContext().permissionCodes(),
                securityContext().dataScopes(),
                securityContext().primaryOrgId(),
                securityContext().orgIds(),
                securityContext().positionIds(),
                securityContext().traceId()
        );
        String token = accessToken(secondaryAppContext);
        when(authenticationService.availableTenants(1001L, 2L)).thenReturn(multiTenantIdentity().tenants());

        mockMvc.perform(get("/api/v1/auth/tenants")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].tenantId").value("1"))
                .andExpect(jsonPath("$.data[1].tenantId").value("2"));

        verify(authenticationService).availableTenants(1001L, 2L);
    }

    @Test
    void switchesCurrentDeviceTokenAndBindsTheRefreshSessionToTheNewTenant() throws Exception {
        String oldToken = accessToken(securityContext());
        when(authenticationService.createSecurityContext(eq(1001L), eq(2L), any(AppContext.class)))
                .thenReturn(channelSecurityContext());

        String response = mockMvc.perform(put("/api/v1/auth/tenant")
                        .header("Authorization", "Bearer " + oldToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"2"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("AUTHENTICATED"))
                .andExpect(jsonPath("$.data.tenant").doesNotExist())
                .andExpect(jsonPath("$.data.principal").doesNotExist())
                .andExpect(jsonPath("$.data.accessToken", not(oldToken)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String newToken = objectMapper.readTree(response).path("data").path("accessToken").asText();

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenant.tenantId").value("2"));

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + oldToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_SESSION_MISMATCH"));
    }

    @Test
    void switchTenantPreservesBusinessWebRefreshClientType() throws Exception {
        SecurityContext secondaryAppContext = secondaryAppSecurityContext();
        IssuedRefreshSession activeSession = refreshSessionService.create(new CreateRefreshSessionCommand(
                secondaryAppContext,
                RefreshClientType.BUSINESS_WEB,
                "app-b-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));
        String token = tokenService.issueToken(
                activeSession.context().withSessionId(activeSession.sessionId())
        ).accessToken();
        SecurityContext targetContext = secondaryAppSecurityContext(
                new TenantContext(2L, "organization", "ORGANIZATION", "组织租户", 1)
        );
        when(authenticationService.createSecurityContext(eq(1001L), eq(1L), any(AppContext.class)))
                .thenReturn(secondaryAppContext);
        when(authenticationService.createSecurityContext(eq(1001L), eq(2L), any(AppContext.class)))
                .thenReturn(targetContext);

        String response = mockMvc.perform(put("/api/v1/auth/tenant")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"2"}
                                """))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        Long newSessionId = objectMapper.readTree(response).path("data").path("sessionId").asLong();
        RefreshSession newSession = refreshSessionService.requireActiveSession(newSessionId);
        assertThat(newSession.clientType()).isEqualTo(RefreshClientType.BUSINESS_WEB);
        assertThat(newSession.clientCode()).isEqualTo("app-b-web");
    }

    @Test
    void tenantListingAndSwitchRejectApiKeyAuthentication() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyAuthContext());

        mockMvc.perform(get("/api/v1/auth/tenants")
                        .header("Authorization", "ApiKey lex_key_raw_1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
        mockMvc.perform(put("/api/v1/auth/tenant")
                        .header("Authorization", "ApiKey lex_key_raw_1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"2"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void refreshUsesRefreshTokenWithoutAuthorizationHeader() throws Exception {
        LoginResponse login = loginAsResponse();

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(login.refreshToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionId").value(login.sessionId().toString()))
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").value(not(login.refreshToken())));
    }

    @Test
    void refreshRejectsClientCodeThatDoesNotMatchTheRefreshSession() throws Exception {
        LoginResponse login = loginAsResponse();
        AppContext secondaryApp = new AppContext(2L, "app-b", "Secondary App", 0L);
        when(appClientResolver.resolve(eq("app-b-admin-web"), eq(SYS_USER_WEB_CLIENT_TYPES), any()))
                .thenReturn(new AppClientContext(
                        secondaryApp,
                        "app-b-admin-web",
                        RefreshClientType.ADMIN_WEB
                ));

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s","clientCode":"app-b-admin-web"}
                                """.formatted(login.refreshToken())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REFRESH_FAILED"));
    }

    @Test
    void adminLogoutRejectsMiniappRefreshTokenWithControlledFailure() throws Exception {
        IssuedRefreshSession miniappSession = refreshSessionService.create(new CreateRefreshSessionCommand(
                customerAuthContext(), RefreshClientType.MINIAPP, "app-a-miniapp", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));

        mockMvc.perform(post("/api/v1/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(miniappSession.refreshToken())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("AUTH_REFRESH_FAILED"));
    }

    @Test
    void adminLogoutRevokesSessionForResolvedSecondaryAppAdminClient() throws Exception {
        AppContext secondaryApp = new AppContext(2L, "app-b", "Secondary App", 0L);
        SecurityContext secondaryAppContext = new SecurityContext(
                securityContext().tenantContext(),
                secondaryApp,
                securityContext().actor(),
                securityContext().roleCodes(),
                securityContext().permissionCodes(),
                securityContext().dataScopes(),
                securityContext().primaryOrgId(),
                securityContext().orgIds(),
                securityContext().positionIds(),
                securityContext().traceId()
        );
        when(appClientResolver.resolve(eq("app-b-admin-web"), eq(SYS_USER_WEB_CLIENT_TYPES), any()))
                .thenReturn(new AppClientContext(
                        secondaryApp,
                        "app-b-admin-web",
                        RefreshClientType.ADMIN_WEB
                ));
        IssuedRefreshSession refreshSession = refreshSessionService.create(new CreateRefreshSessionCommand(
                secondaryAppContext, RefreshClientType.ADMIN_WEB, "app-b-admin-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));

        mockMvc.perform(post("/api/v1/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s","clientCode":"app-b-admin-web"}
                                """.formatted(refreshSession.refreshToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void rotatedRefreshTokenCannotBeReused() throws Exception {
        LoginResponse login = loginAsResponse();
        refresh(login.refreshToken());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(login.refreshToken())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REFRESH_REUSED"));
    }

    @Test
    void protectedSysUserApiRejectsMissingBearerToken() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHORIZED"));
    }

    @Test
    void currentIdentityAcceptsApiKeyAuthorizationHeader() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyAuthContext());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "ApiKey lex_key_raw_1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.principal.principalId").value("1001"))
                .andExpect(jsonPath("$.data.dataScopes[0].resourceCode").value("order:order"))
                .andExpect(jsonPath("$.data.dataScopes[0].scopeType").value("ALL"));

        verify(apiKeyApplicationService).authenticateApiKey(new AuthenticateApiKeyCommand(
                "lex_key_raw_1",
                "127.0.0.1"
        ));
    }

    @Test
    void changePasswordRejectsApiKeyAuthentication() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyAuthContext());

        mockMvc.perform(put("/api/v1/auth/password")
                        .header("Authorization", "ApiKey lex_key_raw_1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "currentPassword": "secret",
                                  "newPassword": "new-secret"
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void publicApiLeavesContextEmptyWithoutCredential() throws Exception {
        mockMvc.perform(get("/api/v1/test/public"))
                .andExpect(status().isOk())
                .andExpect(content().string("NONE"));
    }

    @Test
    void sysUserEndpointRejectsCustomerPrincipal() throws Exception {
        String token = accessToken(customerAuthContext());

        mockMvc.perform(get("/api/v1/test/permission")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));
    }

    @Test
    void clientTenantHeaderDoesNotAffectCustomerToken() throws Exception {
        String token = accessToken(customerAuthContext());

        mockMvc.perform(get("/api/v1/test/customer")
                        .header("Authorization", "Bearer " + token)
                        .header(CLIENT_TENANT_HEADER, "999"))
                .andExpect(status().isOk())
                .andExpect(content().string("5001"));
    }

    @Test
    void rejectsAmbiguousCredentialsBeforeLoadingOrRecordingApiKeyUse() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyAuthContext());
        for (String authorization : List.of("Bearer unused", "ApiKey unused")) {
            mockMvc.perform(get("/api/v1/auth/me")
                            .header("Authorization", authorization)
                            .header("X-Api-Key", "unused"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("AUTH_UNAUTHORIZED"));
        }
        mockMvc.perform(get("/api/v1/auth/me").header("X-Api-Key", "first", "second"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "ApiKey first", "ApiKey second"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(apiKeyApplicationService);
    }

    @Test
    void apiKeyRequiresExplicitEndpointOptIn() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyAuthContext());

        mockMvc.perform(get("/api/v1/test/api-key-default-denied")
                        .header("Authorization", "ApiKey lex_key_raw_1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        mockMvc.perform(get("/api/v1/test/api-key-allowed")
                        .header("Authorization", "ApiKey lex_key_raw_1"))
                .andExpect(status().isOk())
                .andExpect(content().string("API_KEY"));
    }

    @Test
    void clientTenantHeaderCannotChangeTokenTenant() throws Exception {
        String token = accessToken(securityContext());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + token)
                        .header(CLIENT_TENANT_HEADER, "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenant.tenantId").value("1"));
    }

    @Test
    void multiMembershipTokenWorksWithoutTenantHeader() throws Exception {
        String token = accessToken(multiTenantSecurityContext());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.tenant.tenantId").value("1"));
    }

    @Test
    void clientTenantHeaderCannotSelectAnotherAvailableTenant() throws Exception {
        String token = accessToken(multiTenantSecurityContext());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + token)
                        .header(CLIENT_TENANT_HEADER, "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenant.tenantId").value("1"));
    }

    @Test
    void changeOwnPasswordUsesAuthenticatedTenantAndPrincipal() throws Exception {
        String token = accessToken(securityContext());

        mockMvc.perform(put("/api/v1/auth/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "currentPassword": "secret",
                                  "newPassword": "new-secret"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.code").value("SUCCESS"));

        verify(authenticationService).changeOwnPassword(new ChangeOwnPasswordCommand(
                1001L,
                "secret",
                "new-secret"
        ));
    }

    @Test
    void permissionAnnotationRejectsDeniedDecision() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        String token = accessToken(securityContext());

        mockMvc.perform(get("/api/v1/test/permission")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void permissionAnnotationIgnoresClientTenantParameter() throws Exception {
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.allowed());
        String token = accessToken(securityContext());

        mockMvc.perform(get("/api/v1/test/permission-target")
                        .header("Authorization", "Bearer " + token)
                        .param("tenantId", "2"))
                .andExpect(status().isOk());

        ArgumentCaptor<AuthorizationRequest> requestCaptor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), requestCaptor.capture());
        assertThat(requestCaptor.getValue().resourceTenantId()).isEqualTo(1L);
    }

    @Test
    void permissionAnnotationUsesTokenTenant() throws Exception {
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.allowed());
        String token = accessToken(securityContext());

        mockMvc.perform(get("/api/v1/test/permission-target")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        ArgumentCaptor<AuthorizationRequest> requestCaptor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), requestCaptor.capture());
        assertThat(requestCaptor.getValue().resourceTenantId()).isEqualTo(1L);
    }

    @Test
    void controllerExceptionsUseGlobalWebResponse() throws Exception {
        String token = accessToken(securityContext());

        mockMvc.perform(get("/api/v1/test/bad-request")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("bad argument"));
    }

    @Test
    void applicationExceptionsUseGlobalWebResponseWithoutModuleSpecificHandler() throws Exception {
        String token = accessToken(securityContext());

        mockMvc.perform(get("/api/v1/test/application-not-found")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("TEST_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("test resource missing"));

        mockMvc.perform(get("/api/v1/test/application-conflict")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("TEST_CONFLICT"))
                .andExpect(jsonPath("$.message").value("test conflict"));
    }

    @TestConfiguration
    static class TestControllerConfiguration {

        @Bean
        TestProtectedController testProtectedController() {
            return new TestProtectedController();
        }

        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-07-07T00:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        @Primary
        RefreshSessionService testRefreshSessionService(Clock clock) {
            AtomicInteger sequence = new AtomicInteger();
            return new RefreshSessionService(
                    new TestRefreshSessionRepository(),
                    () -> "refresh-token-" + sequence.incrementAndGet(),
                    token -> "hash:" + token,
                    clock,
                    new RefreshSessionTtlPolicy(Duration.ofDays(7), Duration.ofDays(30), Duration.ofDays(90)), new io.saasforge.authsession.adapter.security.NativeOnlyExternalSessionAuthority()
            );
        }
    }

    @RestController
    @RequirePrincipal(PrincipalType.SYS_USER)
    static class TestProtectedController {

        @GetMapping("/api/v1/test/public")
        @PublicApi
        String publicEndpoint() {
            return SecurityContextHolder.getContext()
                    .map(context -> context.actor().actorType().name())
                    .orElse("NONE");
        }

        @GetMapping("/api/v1/test/customer")
        @RequirePrincipal(PrincipalType.CUSTOMER)
        String customerEndpoint() {
            return SecurityContextHolder.requireContext().actor().actorId().toString();
        }

        @GetMapping("/api/v1/test/api-key-default-denied")
        @RequirePrincipal(PrincipalType.SYS_USER)
        String apiKeyDefaultDenied() {
            return "unexpected";
        }

        @GetMapping("/api/v1/test/api-key-allowed")
        @RequirePrincipal(PrincipalType.SYS_USER)
        @AllowAuthenticationMethods({AuthenticationMethod.BEARER, AuthenticationMethod.API_KEY})
        String apiKeyAllowed() {
            return SecurityContextHolder.requireContext().authMethod().name();
        }

        @GetMapping("/api/v1/test/permission")
        @RequirePermission(permissionCode = "order:read", resourceCode = "order:order", scope = DataScopeType.ALL)
        String permissionProtected() {
            return SecurityContextHolder.requireContext().actor().actorId().toString();
        }

        @GetMapping("/api/v1/test/permission-target")
        @RequirePermission(
                permissionCode = "order:read",
                resourceCode = "order:order",
                scope = DataScopeType.ALL
        )
        String permissionProtectedWithTargetTenant() {
            return SecurityContextHolder.requireContext().actor().actorId().toString();
        }

        @GetMapping("/api/v1/test/bad-request")
        String badRequest() {
            throw new IllegalArgumentException("bad argument");
        }

        @GetMapping("/api/v1/test/application-not-found")
        String applicationNotFound() {
            throw new ApplicationException(ErrorType.NOT_FOUND, "TEST_NOT_FOUND", "test resource missing");
        }

        @GetMapping("/api/v1/test/application-conflict")
        String applicationConflict() {
            throw new ApplicationException(ErrorType.CONFLICT, "TEST_CONFLICT", "test conflict");
        }
    }

    private SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of("order:read"),
                List.of(new SecurityDataScope("order:order", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-1"
        );
    }

    private AppContext secondaryAppApp() {
        return new AppContext(2L, "app-b", "Secondary App", 0L);
    }

    private SecurityContext secondaryAppSecurityContext() {
        return secondaryAppSecurityContext(new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1));
    }

    private SecurityContext secondaryAppSecurityContext(TenantContext tenantContext) {
        return new SecurityContext(
                tenantContext,
                secondaryAppApp(),
                Set.of(1L, 2L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of("order:read"),
                List.of(new SecurityDataScope("order:order", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-app-b"
        );
    }

    private SecurityContext scopedSecurityContext(AppContext app, List<SecurityDataScope> scopes,
            AuthenticationMethod authenticationMethod) {
        SecurityContext base = securityContext();
        return new SecurityContext(base.tenantContext(), app, base.actor(), base.roleCodes(),
                base.permissionCodes(), scopes, base.primaryOrgId(), base.orgIds(), base.positionIds(),
                base.traceId(), authenticationMethod);
    }

    private SecurityContext channelSecurityContext() {
        return new SecurityContext(
                new TenantContext(2L, "organization", "ORGANIZATION", "组织租户", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                Set.of(1L, 2L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of("order:read"),
                List.of(new SecurityDataScope("order:order", DataScopeType.ALL, null)),
                2002L,
                Set.of(2002L),
                Set.of(3002L),
                "trace-2"
        );
    }

    private AuthenticatedIamIdentity singleTenantIdentity() {
        return new AuthenticatedIamIdentity(
                1001L,
                "Admin",
                List.of(new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1))
        );
    }

    private AuthenticatedIamIdentity multiTenantIdentity() {
        return new AuthenticatedIamIdentity(
                1001L,
                "Admin",
                List.of(
                        new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1),
                        new TenantContext(2L, "organization", "ORGANIZATION", "组织租户", 1)
                )
        );
    }

    private SecurityContext multiTenantSecurityContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                Set.of(1L, 2L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of("order:read"),
                List.of(new SecurityDataScope("order:order", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-1"
        );
    }

    private SecurityContext customerAuthContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 5001L, "Customer", null),
                Set.of(),
                Set.of(),
                List.of(new SecurityDataScope("customer", DataScopeType.SELF, "5001")),
                "trace-1"
        );
    }

    private SecurityContext apiKeyAuthContext() {
        SecurityContext context = securityContext();
        return new SecurityContext(
                context.tenantContext(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                context.actor(),
                context.roleCodes(),
                context.permissionCodes(),
                context.dataScopes(),
                context.primaryOrgId(),
                context.orgIds(),
                context.positionIds(),
                context.traceId(),
                AuthenticationMethod.API_KEY
        );
    }

    private String accessToken(SecurityContext context) {
        registerTestBearerContext(context);
        if (context.actor().actorType() == PrincipalType.SYS_USER) {
            when(authenticationService.createSecurityContext(
                    eq(context.actor().actorId()),
                    eq(context.tenantId()),
                    any(AppContext.class)
            )).thenReturn(context);
        }
        IssuedRefreshSession refreshSession = refreshSessionService.create(new CreateRefreshSessionCommand(
                context,
                RefreshClientType.ADMIN_WEB,
                "platform-admin-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));
        return tokenService.issueToken(refreshSession.context().withSessionId(refreshSession.sessionId())).accessToken();
    }

    private LoginResponse loginAsResponse() throws Exception {
        when(authenticationService.authenticateCredentials(any(), eq(1L))).thenReturn(singleTenantIdentity());
        when(authenticationService.createSecurityContext(eq(1001L), eq(1L), any(AppContext.class))).thenReturn(securityContext());
        String json = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "admin",
                                  "password": "secret"
                                }
                                """))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.treeToValue(objectMapper.readTree(json).path("data"), LoginResponse.class);
    }

    private LoginResponse refresh(String refreshToken) throws Exception {
        String json = mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(refreshToken)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.treeToValue(objectMapper.readTree(json).path("data"), LoginResponse.class);
    }

    private record LoginResponse(
            String accessToken,
            String refreshToken,
            Long sessionId,
            AppContext app
    ) {
    }

    private static final class TestRefreshSessionRepository implements RefreshSessionRepository {

        private final AtomicLong ids = new AtomicLong(1000L);
        private final Map<Long, RefreshSession> sessions = new LinkedHashMap<>();
        private final Map<Long, RefreshToken> tokens = new LinkedHashMap<>();

        @Override
        public RefreshSession saveSession(RefreshSession session) {
            RefreshSession saved = session.id() == null ? session.withId(ids.incrementAndGet()) : session;
            sessions.put(saved.id(), saved);
            return saved;
        }

        @Override
        public RefreshToken saveToken(RefreshToken token) {
            RefreshToken saved = token.id() == null ? token.withId(ids.incrementAndGet()) : token;
            tokens.put(saved.id(), saved);
            return saved;
        }

        @Override
        public Optional<RefreshTokenBundle> findByTokenHashForUpdate(String tokenHash) {
            return tokens.values().stream()
                    .filter(token -> token.tokenHash().equals(tokenHash))
                    .findFirst()
                    .map(token -> new RefreshTokenBundle(sessions.get(token.sessionId()), token));
        }

        @Override
        public Optional<RefreshTokenBundle> findActiveTokenBySessionIdForUpdate(Long sessionId) {
            return tokens.values().stream()
                    .filter(token -> Objects.equals(token.sessionId(), sessionId))
                    .filter(token -> token.status() == RefreshTokenStatus.ACTIVE)
                    .reduce((first, second) -> second)
                    .map(token -> new RefreshTokenBundle(sessions.get(token.sessionId()), token));
        }

        @Override
        public Optional<RefreshSession> findSession(Long sessionId) {
            return Optional.ofNullable(sessions.get(sessionId));
        }

        @Override
        public void updateSession(RefreshSession session) {
            sessions.put(session.id(), session);
        }

        @Override
        public void updateToken(RefreshToken token) {
            tokens.put(token.id(), token);
        }

        @Override
        public void revokeSessionTokens(Long sessionId, Instant now) {
            tokens.replaceAll((id, token) -> Objects.equals(token.sessionId(), sessionId) ? token.revoke(now) : token);
        }

        public int revokeExternalIdentityGlobally(String sourceCode, Long identityId, long version,
                Instant now, String reference) {
            throw new UnsupportedOperationException("Native fixture does not accept external identity revocation");
        }

        @Override
        public int revokeByPrincipal(
                Long tenantId,
                PrincipalType principalType,
                Long principalId,
                RefreshClientType clientType,
                String clientCode,
                Instant now,
                String reason
        ) {
            List<Long> matchedSessionIds = sessions.values().stream()
                    .filter(session -> Objects.equals(session.tenantId(), tenantId))
                    .filter(session -> session.principalType() == principalType)
                    .filter(session -> Objects.equals(session.principalId(), principalId))
                    .filter(session -> session.clientType() == clientType)
                    .filter(session -> session.clientCode().equals(clientCode))
                    .map(RefreshSession::id)
                    .toList();
            matchedSessionIds.forEach(sessionId -> {
                sessions.computeIfPresent(sessionId, (ignored, session) -> session.revoke(now, reason));
                revokeSessionTokens(sessionId, now);
            });
            return matchedSessionIds.size();
        }
    }
}
