package io.saasforge.app.web.security;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.auth.token.AccessTokenClaims;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackContextHolder;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassification;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassifier;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.authsession.application.RefreshSessionFailure;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshSessionStatus;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import io.saasforge.verification.application.GrantAuthenticationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class AuthenticationInterceptorTest {

    private static final Instant NOW = Instant.parse("2026-07-15T10:00:00Z");

    @AfterEach
    void clearContexts() {
        SecurityContextHolder.clear();
        AsyncJobWritebackContextHolder.clearContext();
    }

    @Test
    void declaredScopedTokenReturnsUnauthorizedWhenTokenServiceIsAbsent() throws Exception {
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        AuthenticationInterceptor interceptor = interceptor(provider(null), ordinaryTokenService);
        SecurityContextHolder.setContext(presetContext());
        AsyncJobWritebackContextHolder.setContext(context());
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/v1/async-jobs/9001/progress");
        request.addHeader(
                "Authorization",
                "Bearer eyJ0eXAiOiJhc3luYy1qb2Itd3JpdGViYWNrIn0.payload.signature"
        );
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler("progress"));

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(SecurityContextHolder.getContext()).isEmpty();
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
        verifyNoInteractions(ordinaryTokenService);
    }

    @Test
    void oversizedDedicatedTokenIsRejectedWithoutOrdinaryAuthentication() throws Exception {
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        AuthenticationInterceptor interceptor = interceptor(provider(null), ordinaryTokenService);
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"typ\":\"async-job-writeback\"}".getBytes(StandardCharsets.UTF_8)
        );
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/v1/async-jobs/9001/progress");
        request.addHeader("Authorization", "Bearer " + header + "." + "a".repeat(5_000) + ".signature");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("progress"))).isFalse();

        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(ordinaryTokenService);
    }

    @Test
    void malformedDuplicateDedicatedTypeIsRejectedWithoutOrdinaryAuthentication() throws Exception {
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        AuthenticationInterceptor interceptor = interceptor(provider(null), ordinaryTokenService);
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"typ\":\"async-job-writeback\",\"typ\":\"other\"}".getBytes(StandardCharsets.UTF_8)
        );
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/v1/async-jobs/9001/progress");
        request.addHeader("Authorization", "Bearer " + header + ".payload.signature");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("progress"))).isFalse();

        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(ordinaryTokenService);
    }

    @Test
    void configuredHmacWritebackServiceDoesNotRepeatOrdinaryTokenClassification() throws Exception {
        var count = new java.util.concurrent.atomic.AtomicInteger();
        var parser = new io.saasforge.asynctask.adapter.security.CompactAsyncJobWritebackTokenClassifier(
                new tools.jackson.databind.json.JsonMapper());
        AsyncJobWritebackTokenClassifier classifier = token -> {
            count.incrementAndGet();
            return parser.classify(token);
        };
        var service = new io.saasforge.asynctask.adapter.security.HmacAsyncJobWritebackTokenService(
                new tools.jackson.databind.json.JsonMapper(), Clock.fixed(NOW, ZoneOffset.UTC), "test",
                java.util.Map.of("test", Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8))),
                java.time.Duration.ofHours(2), java.time.Duration.ZERO, classifier);
        String token = compact("{\"typ\":\"JWT\"}");
        var nativeTokens = mock(AuthTokenService.class);
        when(nativeTokens.parse(token)).thenThrow(new AuthTokenException("invalid native token"));
        var interceptor = interceptor(provider(service), nativeTokens, provider(null), provider(null),
                new EndpointSecurityPolicyResolver(), classifier);
        var request = new MockHttpServletRequest("GET", "/api/v1/secured-test");
        request.addHeader("Authorization", "Bearer " + token);
        var response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("securedEndpoint"))).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(count.get()).isEqualTo(1);
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
    }

    @Test
    void customTokenServiceCreatesOnlyWritebackContext() throws Exception {
        AsyncJobWritebackTokenService tokenService = mock(AsyncJobWritebackTokenService.class);
        AsyncJobWritebackContext context = context();
        when(tokenService.supports("custom-scoped-token")).thenReturn(true);
        when(tokenService.supports("custom-scoped-token", AsyncJobWritebackTokenClassification.ORDINARY)).thenCallRealMethod();
        when(tokenService.verify("custom-scoped-token", NOW)).thenReturn(context);
        AuthenticationInterceptor interceptor = interceptor(provider(tokenService));
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/v1/async-jobs/9001/progress");
        request.addHeader("Authorization", "Bearer custom-scoped-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler("progress"));

        assertThat(allowed).isTrue();
        assertThat(SecurityContextHolder.getContext()).isEmpty();
        assertThat(AsyncJobWritebackContextHolder.getContext()).contains(context);
        verify(tokenService).verify("custom-scoped-token", NOW);
    }

    @Test
    void apiKeyAdmissionIsCheckedBeforeDedicatedWritebackAuthentication() throws Exception {
        AsyncJobWritebackTokenService writebacks = mock(AsyncJobWritebackTokenService.class);
        when(writebacks.verify("scoped", NOW)).thenReturn(context());
        when(writebacks.supports(eq("scoped"), any())).thenReturn(true);
        var interceptor = interceptor(provider(writebacks));
        var request = new MockHttpServletRequest("PATCH", "/api/v1/async-jobs/9001/progress");
        request.addHeader("Authorization", "Bearer scoped");
        request.addHeader("X-Api-Key", "unused");
        var response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("progress"))).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        verifyNoInteractions(writebacks);
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
        assertThat(SecurityContextHolder.getContext()).isEmpty();
    }

    @Test
    void publicEndpointWithAnExplicitPrincipalStillChecksSuppliedCredentials() throws Exception {
        var grants = mock(GrantAuthenticationService.class);
        when(grants.tryAuthenticate("grant")).thenReturn(java.util.Optional.of(grantContext()));
        var interceptor = interceptorWithGrantService(grants, mock(AuthTokenService.class));
        var request = new MockHttpServletRequest("GET", "/api/v1/public-test");
        var response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request, response, handler("optionalUser"))).isTrue();
        request.addHeader("Authorization", "Bearer grant");

        assertThat(interceptor.preHandle(request, response, handler("optionalUser"))).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("AUTH_PRINCIPAL_DENIED");
        assertThat(SecurityContextHolder.getContext()).isEmpty();
    }

    @Test
    void publicEndpointRejectsValidDedicatedTokenWithoutCreatingUserContext() throws Exception {
        AsyncJobWritebackTokenService tokenService = mock(AsyncJobWritebackTokenService.class);
        String token = compact("{\"typ\":\"async-job-writeback\"}");
        when(tokenService.verify(token, NOW)).thenReturn(context());
        AuthenticationInterceptor interceptor = interceptor(provider(tokenService));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/public-test");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("publicEndpoint"))).isFalse();

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(SecurityContextHolder.getContext()).isEmpty();
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
    }

    @Test
    void publicEndpointRejectsInvalidDedicatedTokenAsUnauthorized() throws Exception {
        AsyncJobWritebackTokenService tokenService = mock(AsyncJobWritebackTokenService.class);
        String token = compact("{\"typ\":\"async-job-writeback\"}");
        when(tokenService.verify(token, NOW)).thenThrow(new IllegalArgumentException("invalid signature"));
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        AuthenticationInterceptor interceptor = interceptor(provider(tokenService), ordinaryTokenService);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/public-test");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("publicEndpoint"))).isFalse();

        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(ordinaryTokenService);
        assertThat(SecurityContextHolder.getContext()).isEmpty();
    }

    @Test
    void providerFailureClearsHoldersAndNextPublicRequestDoesNotInheritThem() throws Exception {
        @SuppressWarnings("unchecked")
        ObjectProvider<AsyncJobWritebackTokenService> throwingProvider = mock(ObjectProvider.class);
        when(throwingProvider.getIfAvailable()).thenThrow(new IllegalStateException("provider failed"));
        AuthenticationInterceptor interceptor = interceptor(throwingProvider);
        SecurityContextHolder.setContext(presetContext());
        AsyncJobWritebackContextHolder.setContext(context());
        MockHttpServletRequest failed = new MockHttpServletRequest("GET", "/api/v1/public-test");
        failed.addHeader("Authorization", "Bearer " + compact("{\"typ\":\"JWT\"}"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> interceptor.preHandle(
                failed, new MockHttpServletResponse(), handler("publicEndpoint")
        )).isInstanceOf(IllegalStateException.class);
        assertThat(SecurityContextHolder.getContext()).isEmpty();
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();

        MockHttpServletRequest next = new MockHttpServletRequest("GET", "/api/v1/public-test");
        assertThat(interceptor.preHandle(next, new MockHttpServletResponse(), handler("publicEndpoint"))).isTrue();
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
        assertThat(SecurityContextHolder.getContext()).isEmpty();
    }

    @Test
    void publicEndpointUsesValidBearerSecurityContextWhenCredentialsAreProvided() throws Exception {
        String token = compact("{\"typ\":\"JWT\"}");
        AccessTokenClaims claims = new AccessTokenClaims(
                1L,
                "app-one",
                1L,
                PrincipalType.SYS_USER,
                1001L,
                9001L,
                NOW.minusSeconds(60),
                NOW.plusSeconds(600)
        );
        SecurityContext rebuilt = securityContext();
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        when(ordinaryTokenService.parse(token)).thenReturn(claims);
        IamAuthenticationService iamService = mock(IamAuthenticationService.class);
        when(iamService.createSecurityContext(
                eq(1001L),
                eq(1L),
                any(io.saasforge.security.AppContext.class)
        )).thenReturn(rebuilt);
        RefreshSessionService refreshSessionService = mock(RefreshSessionService.class);
        when(refreshSessionService.requireActiveSession(9001L)).thenReturn(activeSession(
                9001L,
                1L,
                PrincipalType.SYS_USER,
                1001L
        ));
        AuthenticationInterceptor interceptor = interceptor(
                provider(null), ordinaryTokenService, provider(iamService), provider(null),
                provider(refreshSessionService), new EndpointSecurityPolicyResolver()
        );
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/public-test");
        request.addHeader("Authorization", "Bearer " + token);

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), handler("publicEndpoint"))).isTrue();

        assertThat(SecurityContextHolder.getContext()).contains(rebuilt.withSessionId(9001L));
    }

    @Test
    void publicEndpointRejectsInvalidBearerInsteadOfFallingBackToAnonymous() throws Exception {
        String token = compact("{\"typ\":\"JWT\"}");
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        when(ordinaryTokenService.parse(token)).thenThrow(new AuthTokenException("invalid auth token"));
        AuthenticationInterceptor interceptor = interceptor(provider(null), ordinaryTokenService);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/public-test");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("publicEndpoint"))).isFalse();

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(SecurityContextHolder.getContext()).isEmpty();
    }

    @Test
    void callbackPublicEndpointWithoutCredentialsDoesNotCreateAnonymousContext() throws Exception {
        AuthenticationInterceptor interceptor = interceptor(provider(null), mock(AuthTokenService.class));

        assertThat(interceptor.preHandle(
                new MockHttpServletRequest("POST", "/api/v1/provider/callback"),
                new MockHttpServletResponse(),
                handler("callbackEndpoint")
        )).isTrue();

        assertThat(SecurityContextHolder.getContext()).isEmpty();
    }

    @Test
    void ordinaryJwtRebuildsSysUserContextFromCompactClaims() throws Exception {
        String token = compact("{\"typ\":\"JWT\"}");
        AccessTokenClaims claims = new AccessTokenClaims(
                1L,
                "app-one",
                1L,
                PrincipalType.SYS_USER,
                1001L,
                9001L,
                NOW.minusSeconds(60),
                NOW.plusSeconds(600)
        );
        SecurityContext rebuilt = securityContext();
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        when(ordinaryTokenService.parse(token)).thenReturn(claims);
        IamAuthenticationService iamService = mock(IamAuthenticationService.class);
        when(iamService.createSecurityContext(
                eq(1001L),
                eq(1L),
                any(io.saasforge.security.AppContext.class)
        )).thenReturn(rebuilt);
        RefreshSessionService refreshSessionService = mock(RefreshSessionService.class);
        when(refreshSessionService.requireActiveSession(9001L)).thenReturn(activeSession(
                9001L,
                1L,
                PrincipalType.SYS_USER,
                1001L
        ));
        AuthenticationInterceptor interceptor = interceptor(
                provider(null), ordinaryTokenService, provider(iamService), provider(null),
                provider(refreshSessionService), new EndpointSecurityPolicyResolver()
        );
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/secured-test");
        request.addHeader("Authorization", "Bearer " + token);

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), handler("emailVerificationEndpoint"))).isTrue();

        verify(ordinaryTokenService).parse(token);
        verify(refreshSessionService).requireActiveSession(9001L);
        verify(iamService).createSecurityContext(
                eq(1001L),
                eq(1L),
                any(io.saasforge.security.AppContext.class)
        );
        assertThat(SecurityContextHolder.getContext()).contains(rebuilt.withSessionId(9001L));
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
    }

    @Test
    void grantBearerAuthenticatesBeforeOrdinaryJwtParsing() throws Exception {
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        GrantAuthenticationService grantService = mock(GrantAuthenticationService.class);
        SecurityContext grantContext = grantContext();
        when(grantService.supports("grant-code-1")).thenReturn(true);
        when(grantService.tryAuthenticate("grant-code-1")).thenReturn(java.util.Optional.of(grantContext));
        AuthenticationInterceptor interceptor = interceptorWithGrantService(grantService, ordinaryTokenService);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/verifications/sms/challenges");
        request.addHeader("Authorization", "Bearer grant-code-1");

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), handler("emailVerificationEndpoint"))).isTrue();

        assertThat(SecurityContextHolder.getContext()).contains(grantContext);
        verifyNoInteractions(ordinaryTokenService);
    }

    @Test
    void customerBearerIsRejectedForAuthenticatedEmailVerificationEndpoint() throws Exception {
        String token = compact("{\"typ\":\"JWT\"}");
        AccessTokenClaims claims = new AccessTokenClaims(
                1L,
                "app-one",
                1L,
                PrincipalType.CUSTOMER,
                2001L,
                9001L,
                NOW.minusSeconds(60),
                NOW.plusSeconds(600)
        );
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        when(ordinaryTokenService.parse(token)).thenReturn(claims);
        RefreshSessionService refreshSessionService = mock(RefreshSessionService.class);
        when(refreshSessionService.requireActiveSession(9001L)).thenReturn(activeSession(
                9001L,
                1L,
                PrincipalType.CUSTOMER,
                2001L
        ));
        AuthenticationInterceptor interceptor = interceptor(
                provider(null),
                ordinaryTokenService,
                provider(null),
                provider(null),
                provider(refreshSessionService),
                new EndpointSecurityPolicyResolver()
        );
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/verifications/email/challenges");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("emailVerificationEndpoint"))).isFalse();

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("AUTH_UNAUTHORIZED");
        assertThat(SecurityContextHolder.getContext()).isEmpty();
    }

    @Test
    void missingBearerIsUnauthorizedForAuthenticatedEmailVerificationEndpoint() throws Exception {
        AuthenticationInterceptor interceptor = interceptor(provider(null), mock(AuthTokenService.class));
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(
                new MockHttpServletRequest("POST", "/api/v1/verifications/email/challenges"),
                response,
                handler("emailVerificationEndpoint")
        )).isFalse();

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(SecurityContextHolder.getContext()).isEmpty();
    }

    @Test
    void bearerTokenWithMismatchedRefreshSessionIsRejectedBeforeIamLookup() throws Exception {
        String token = compact("{\"typ\":\"JWT\"}");
        AccessTokenClaims claims = new AccessTokenClaims(
                1L,
                "app-one",
                2L,
                PrincipalType.SYS_USER,
                1001L,
                9001L,
                NOW.minusSeconds(60),
                NOW.plusSeconds(600)
        );
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        when(ordinaryTokenService.parse(token)).thenReturn(claims);
        IamAuthenticationService iamService = mock(IamAuthenticationService.class);
        RefreshSessionService refreshSessionService = mock(RefreshSessionService.class);
        when(refreshSessionService.requireActiveSession(9001L)).thenReturn(activeSession(
                9001L,
                1L,
                PrincipalType.SYS_USER,
                1001L
        ));
        AuthenticationInterceptor interceptor = interceptor(
                provider(null), ordinaryTokenService, provider(iamService), provider(null),
                provider(refreshSessionService), new EndpointSecurityPolicyResolver()
        );
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/secured-test");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("securedEndpoint"))).isFalse();

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("AUTH_SESSION_MISMATCH");
        verifyNoInteractions(iamService);
        assertThat(SecurityContextHolder.getContext()).isEmpty();
    }

    @Test
    void bearerTokenWithoutSessionIsRejected() throws Exception {
        String token = compact("{\"typ\":\"JWT\"}");
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        when(ordinaryTokenService.parse(token)).thenThrow(new AuthTokenException("invalid auth token"));
        IamAuthenticationService iamService = mock(IamAuthenticationService.class);
        AuthenticationInterceptor interceptor = interceptor(
                provider(null), ordinaryTokenService, provider(iamService), provider(null),
                provider(mock(RefreshSessionService.class)), new EndpointSecurityPolicyResolver()
        );
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/secured-test");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("securedEndpoint"))).isFalse();

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("AUTH_UNAUTHORIZED");
        assertThat(SecurityContextHolder.getContext()).isEmpty();
        verifyNoInteractions(iamService);
    }

    @Test
    void bearerTokenWithRevokedSessionIsRejected() throws Exception {
        String token = compact("{\"typ\":\"JWT\"}");
        AccessTokenClaims claims = new AccessTokenClaims(
                1L,
                "app-one",
                1L,
                PrincipalType.SYS_USER,
                1001L,
                9001L,
                NOW.minusSeconds(60),
                NOW.plusSeconds(600)
        );
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        when(ordinaryTokenService.parse(token)).thenReturn(claims);
        IamAuthenticationService iamService = mock(IamAuthenticationService.class);
        RefreshSessionService refreshSessionService = mock(RefreshSessionService.class);
        when(refreshSessionService.requireActiveSession(9001L))
                .thenThrow(new RefreshSessionException(RefreshSessionFailure.REVOKED, "refresh session revoked"));
        AuthenticationInterceptor interceptor = interceptor(
                provider(null), ordinaryTokenService, provider(iamService), provider(null),
                provider(refreshSessionService), new EndpointSecurityPolicyResolver()
        );
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/secured-test");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("securedEndpoint"))).isFalse();

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("AUTH_SESSION_REVOKED");
        assertThat(SecurityContextHolder.getContext()).isEmpty();
        verifyNoInteractions(iamService);
    }

    @Test
    void customClassifierInvalidDecisionPreventsOrdinaryAuthentication() throws Exception {
        String token = compact("{\"typ\":\"JWT\"}");
        AsyncJobWritebackTokenClassifier classifier = mock(AsyncJobWritebackTokenClassifier.class);
        when(classifier.classify(token)).thenReturn(AsyncJobWritebackTokenClassification.INVALID);
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        AuthenticationInterceptor interceptor = interceptor(
                provider(null), ordinaryTokenService, provider(null), provider(null),
                new EndpointSecurityPolicyResolver(), classifier
        );
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/secured-test");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, handler("securedEndpoint"))).isFalse();

        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(ordinaryTokenService);
        assertThat(SecurityContextHolder.getContext()).isEmpty();
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
    }

    @Test
    void customClassifierDedicatedDecisionUsesScopedAuthentication() throws Exception {
        String token = compact("{\"typ\":\"JWT\"}");
        AsyncJobWritebackTokenClassifier classifier = mock(AsyncJobWritebackTokenClassifier.class);
        when(classifier.classify(token)).thenReturn(AsyncJobWritebackTokenClassification.DEDICATED);
        AsyncJobWritebackTokenService writebackTokenService = mock(AsyncJobWritebackTokenService.class);
        when(writebackTokenService.verify(token, NOW)).thenReturn(context());
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        AuthenticationInterceptor interceptor = interceptor(
                provider(writebackTokenService), ordinaryTokenService, provider(null), provider(null),
                new EndpointSecurityPolicyResolver(), classifier
        );
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/v1/async-jobs/9001/progress");
        request.addHeader("Authorization", "Bearer " + token);

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), handler("progress"))).isTrue();

        verify(writebackTokenService).verify(token, NOW);
        verifyNoInteractions(ordinaryTokenService);
        assertThat(SecurityContextHolder.getContext()).isEmpty();
        assertThat(AsyncJobWritebackContextHolder.getContext()).contains(context());
    }

    @Test
    void authorizationFailureClearsBothContextHolders() throws Exception {
        String token = compact("{\"typ\":\"JWT\"}");
        AccessTokenClaims claims = new AccessTokenClaims(
                1L,
                "app-one",
                1L,
                PrincipalType.SYS_USER,
                1001L,
                9001L,
                NOW.minusSeconds(60),
                NOW.plusSeconds(600)
        );
        SecurityContext context = securityContext();
        AuthTokenService ordinaryTokenService = mock(AuthTokenService.class);
        when(ordinaryTokenService.parse(token)).thenReturn(claims);
        IamAuthenticationService iamService = mock(IamAuthenticationService.class);
        when(iamService.createSecurityContext(
                eq(1001L),
                eq(1L),
                any(io.saasforge.security.AppContext.class)
        )).thenReturn(context);
        AuthorizationPort failingPort = mock(AuthorizationPort.class);
        RefreshSessionService refreshSessionService = mock(RefreshSessionService.class);
        when(refreshSessionService.requireActiveSession(9001L)).thenReturn(activeSession(
                9001L,
                1L,
                PrincipalType.SYS_USER,
                1001L
        ));
        when(failingPort.authorize(any(), any())).thenThrow(new IllegalStateException("authorization failed"));
        AuthenticationInterceptor interceptor = interceptor(
                provider(null), ordinaryTokenService, provider(iamService), provider(failingPort),
                provider(refreshSessionService), new EndpointSecurityPolicyResolver()
        );
        AsyncJobWritebackContextHolder.setContext(context());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/permission-test");
        request.addHeader("Authorization", "Bearer " + token);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> interceptor.preHandle(
                request, new MockHttpServletResponse(), handler("permissionEndpoint")
        )).isInstanceOf(IllegalStateException.class);

        assertThat(SecurityContextHolder.getContext()).isEmpty();
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
    }

    @Test
    void annotationResolutionFailureClearsBothContextHolders() {
        EndpointSecurityPolicyResolver failingResolver = mock(EndpointSecurityPolicyResolver.class);
        when(failingResolver.resolve(any())).thenThrow(new IllegalStateException("annotation resolution failed"));
        AuthenticationInterceptor interceptor = interceptor(
                provider(null), mock(AuthTokenService.class), provider(null), provider(null), failingResolver
        );
        SecurityContextHolder.setContext(presetContext());
        AsyncJobWritebackContextHolder.setContext(context());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> interceptor.preHandle(
                new MockHttpServletRequest("GET", "/api/v1/test"),
                new MockHttpServletResponse(),
                handler("securedEndpoint")
        )).isInstanceOf(IllegalStateException.class);

        assertThat(SecurityContextHolder.getContext()).isEmpty();
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
    }

    @Test
    void nonHandlerMethodAllowsSaaSForgeFallbackAndClearsBothContextHolders() throws Exception {
        EndpointSecurityPolicyResolver resolver = mock(EndpointSecurityPolicyResolver.class);
        AuthenticationInterceptor interceptor = interceptor(
                provider(null), mock(AuthTokenService.class), provider(null), provider(null), resolver
        );
        SecurityContextHolder.setContext(presetContext());
        AsyncJobWritebackContextHolder.setContext(context());

        boolean allowed = interceptor.preHandle(
                new MockHttpServletRequest("GET", "/api/v1/test"),
                new MockHttpServletResponse(),
                new Object()
        );

        assertThat(allowed).isTrue();
        assertThat(SecurityContextHolder.getContext()).isEmpty();
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
        verifyNoInteractions(resolver);
    }

    @Test
    void afterCompletionClearsBothContextHolders() {
        AsyncJobWritebackContextHolder.setContext(context());

        interceptor(provider(null)).afterCompletion(
                new MockHttpServletRequest(), new MockHttpServletResponse(), new Object(), null
        );

        assertThat(SecurityContextHolder.getContext()).isEmpty();
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
    }

    private AuthenticationInterceptor interceptor(ObjectProvider<AsyncJobWritebackTokenService> writebackProvider) {
        return interceptor(writebackProvider, mock(AuthTokenService.class));
    }

    private AuthenticationInterceptor interceptor(
            ObjectProvider<AsyncJobWritebackTokenService> writebackProvider,
            AuthTokenService ordinaryTokenService
    ) {
        return interceptor(
                writebackProvider, ordinaryTokenService, provider(null), provider(null),
                new EndpointSecurityPolicyResolver()
        );
    }

    private AuthenticationInterceptor interceptor(
            ObjectProvider<AsyncJobWritebackTokenService> writebackProvider,
            AuthTokenService ordinaryTokenService,
            ObjectProvider<IamAuthenticationService> iamProvider,
            ObjectProvider<AuthorizationPort> authorizationProvider,
            EndpointSecurityPolicyResolver policyResolver
    ) {
        return interceptor(
                writebackProvider, ordinaryTokenService, iamProvider, authorizationProvider, provider(null), policyResolver,
                new io.saasforge.asynctask.adapter.security.CompactAsyncJobWritebackTokenClassifier(new tools.jackson.databind.json.JsonMapper())
        );
    }

    private AuthenticationInterceptor interceptor(
            ObjectProvider<AsyncJobWritebackTokenService> writebackProvider,
            AuthTokenService ordinaryTokenService,
            ObjectProvider<IamAuthenticationService> iamProvider,
            ObjectProvider<AuthorizationPort> authorizationProvider,
            ObjectProvider<RefreshSessionService> refreshSessionProvider,
            EndpointSecurityPolicyResolver policyResolver
    ) {
        return interceptor(
                writebackProvider, ordinaryTokenService, iamProvider, authorizationProvider, refreshSessionProvider,
                policyResolver,
                new io.saasforge.asynctask.adapter.security.CompactAsyncJobWritebackTokenClassifier(new tools.jackson.databind.json.JsonMapper())
        );
    }

    private AuthenticationInterceptor interceptor(
            ObjectProvider<AsyncJobWritebackTokenService> writebackProvider,
            AuthTokenService ordinaryTokenService,
            ObjectProvider<IamAuthenticationService> iamProvider,
            ObjectProvider<AuthorizationPort> authorizationProvider,
            EndpointSecurityPolicyResolver policyResolver,
            AsyncJobWritebackTokenClassifier classifier
    ) {
        return interceptor(
                writebackProvider, ordinaryTokenService, iamProvider, authorizationProvider, provider(null),
                policyResolver, classifier
        );
    }

    private AuthenticationInterceptor interceptor(
            ObjectProvider<AsyncJobWritebackTokenService> writebackProvider,
            AuthTokenService ordinaryTokenService,
            ObjectProvider<IamAuthenticationService> iamProvider,
            ObjectProvider<AuthorizationPort> authorizationProvider,
            ObjectProvider<RefreshSessionService> refreshSessionProvider,
            EndpointSecurityPolicyResolver policyResolver,
            AsyncJobWritebackTokenClassifier classifier
    ) {
        return new AuthenticationInterceptor(
                ordinaryTokenService,
                provider(null),
                provider(iamProvider.getIfAvailable() == null ? null
                        : new io.saasforge.authsession.application.RefreshPrincipalContextRegistry(List.of(
                                new io.saasforge.app.auth.adapter.IamRefreshPrincipalContextResolver(iamProvider.getIfAvailable())))),
                authorizationProvider,
                writebackProvider,
                refreshSessionProvider,
                provider(null),
                new tools.jackson.databind.json.JsonMapper(),
                classifier,
                Clock.fixed(NOW, ZoneOffset.UTC),
                policyResolver
        );
    }

    private AuthenticationInterceptor interceptorWithGrantService(
            GrantAuthenticationService grantService,
            AuthTokenService ordinaryTokenService
    ) {
        return new AuthenticationInterceptor(
                ordinaryTokenService,
                provider(null),
                provider(null),
                provider(null),
                provider(null),
                provider(null),
                provider(grantService),
                new tools.jackson.databind.json.JsonMapper(),
                new io.saasforge.asynctask.adapter.security.CompactAsyncJobWritebackTokenClassifier(new tools.jackson.databind.json.JsonMapper()),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new EndpointSecurityPolicyResolver()
        );
    }

    private static SecurityContext presetContext() {
        return SecurityContext.anonymousRequest(
                new TenantContext(1L, "admin", "ADMIN", "Admin", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                "trace-preset",
                "test-request:AuthenticationInterceptorTest",
                java.util.Set.of()
        );
    }

    private HandlerMethod handler(String methodName) throws NoSuchMethodException {
        return new HandlerMethod(new TestController(), TestController.class.getDeclaredMethod(methodName));
    }

    @SuppressWarnings("unchecked")
    private <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    private AsyncJobWritebackContext context() {
        return new AsyncJobWritebackContext(1L, 1L, 9001L, 1, "invocation-1", Set.of(AsyncJobWritebackOperation.PROGRESS), NOW.minusSeconds(60), NOW.plusSeconds(600), "key-1");
    }

    private SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of("test:read"),
                List.of(new SecurityDataScope("test", DataScopeType.ALL, null)),
                "trace-1"
        );
    }

    private SecurityContext grantContext() {
        return new SecurityContext(
                new TenantContext(1L, "grant", "GRANT", "Grant", 0L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, 1001L, "Grant", null),
                Set.of(),
                Set.of("verification:sms:create"),
                List.of(),
                "trace-1"
        );
    }

    private RefreshSession activeSession(
            Long sessionId,
            Long tenantId,
            PrincipalType principalType,
            Long principalId
    ) {
        return new RefreshSession(
                sessionId,
                tenantId,
                1L,
                principalType,
                principalId,
                RefreshClientType.ADMIN_WEB,
                "platform-admin-web",
                RefreshSessionStatus.ACTIVE,
                NOW.plusSeconds(3600),
                NOW.plusSeconds(1800),
                NOW.minusSeconds(60),
                null,
                null,
                null,
                NOW.minusSeconds(120),
                NOW.minusSeconds(60),
                0L, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        );
    }

    private static String compact(String header) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(header.getBytes(StandardCharsets.UTF_8)) + ".cGF5bG9hZA.c2lnbmF0dXJl";
    }

    private static final class TestController {

        @AllowAsyncJobWriteback(AsyncJobWritebackOperation.PROGRESS)
        void progress() {
        }

        @PublicApi
        void publicEndpoint() {
        }

        @PublicApi
        @RequirePrincipal(PrincipalType.SYS_USER)
        void optionalUser() {
        }

        @PublicApi
        void callbackEndpoint() {
        }

        @RequirePrincipal(PrincipalType.SYS_USER)
        void securedEndpoint() {
        }

        @RequirePrincipal(PrincipalType.SYS_USER)
        @RequirePermission(permissionCode = "test:read", resourceCode = "test", scope = DataScopeType.ALL)
        void permissionEndpoint() {
        }

        @RequirePrincipal({PrincipalType.GRANT, PrincipalType.CUSTOMER, PrincipalType.SYS_USER})
        @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
        void emailVerificationEndpoint() {
        }
    }
}
