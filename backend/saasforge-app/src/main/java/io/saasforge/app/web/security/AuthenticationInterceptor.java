package io.saasforge.app.web.security;

import java.util.Optional;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.auth.token.AccessTokenClaims;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.support.ClientRequestAttributes;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackContextHolder;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassification;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassifier;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.iam.application.ApiKeyApplicationService;
import io.saasforge.iam.application.AuthenticateApiKeyCommand;
import io.saasforge.authsession.application.RefreshPrincipalContextRegistry;
import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.verification.application.GrantAuthenticationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.TenantContext;
import io.saasforge.security.TraceContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class AuthenticationInterceptor implements HandlerInterceptor {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String API_KEY_PREFIX = "ApiKey ";
    private static final String API_KEY_HEADER = "X-Api-Key";

    private final AuthTokenService tokenService;
    private final ObjectProvider<ApiKeyApplicationService> apiKeyApplicationService;
    private final ObjectProvider<RefreshPrincipalContextRegistry> principalContextRegistry;
    private final ObjectProvider<AuthorizationPort> authorizationPort;
    private final ObjectProvider<AsyncJobWritebackTokenService> asyncJobWritebackTokenService;
    private final ObjectProvider<RefreshSessionService> refreshSessionService;
    private final ObjectProvider<GrantAuthenticationService> grantAuthenticationService;
    private final ObjectMapper objectMapper;
    private final AsyncJobWritebackTokenClassifier tokenClassifier;
    private final Clock clock;
    private final EndpointSecurityPolicyResolver policyResolver;

    public AuthenticationInterceptor(
            AuthTokenService tokenService,
            ObjectProvider<ApiKeyApplicationService> apiKeyApplicationService,
            ObjectProvider<RefreshPrincipalContextRegistry> principalContextRegistry,
            ObjectProvider<AuthorizationPort> authorizationPort,
            ObjectProvider<AsyncJobWritebackTokenService> asyncJobWritebackTokenService,
            ObjectProvider<RefreshSessionService> refreshSessionService,
            ObjectProvider<GrantAuthenticationService> grantAuthenticationService,
            ObjectMapper objectMapper,
            AsyncJobWritebackTokenClassifier tokenClassifier,
            Clock clock,
            EndpointSecurityPolicyResolver policyResolver
    ) {
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService must not be null");
        this.apiKeyApplicationService = Objects.requireNonNull(
                apiKeyApplicationService,
                "apiKeyApplicationService must not be null"
        );
        this.principalContextRegistry = Objects.requireNonNull(
                principalContextRegistry,
                "principalContextRegistry must not be null"
        );
        this.authorizationPort = Objects.requireNonNull(authorizationPort, "authorizationPort must not be null");
        this.asyncJobWritebackTokenService = Objects.requireNonNull(
                asyncJobWritebackTokenService,
                "asyncJobWritebackTokenService must not be null"
        );
        this.refreshSessionService = Objects.requireNonNull(
                refreshSessionService,
                "refreshSessionService must not be null"
        );
        this.grantAuthenticationService = Objects.requireNonNull(
                grantAuthenticationService,
                "grantAuthenticationService must not be null"
        );
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.tokenClassifier = Objects.requireNonNull(tokenClassifier, "tokenClassifier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.policyResolver = Objects.requireNonNull(policyResolver, "policyResolver must not be null");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        clearRequestContexts();
        boolean handedOff = false;
        try {
            handedOff = preHandleRequest(request, response, handler);
            return handedOff;
        } finally {
            if (!handedOff) {
                clearRequestContexts();
            }
        }
    }

    private boolean preHandleRequest(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler
    ) throws IOException {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        EndpointSecurityPolicy policy = policyResolver.resolve(handler);
        // Reject unsupported or ambiguous credentials before authenticating or recording any use.
        if (resolveApiKey(request) != null
                && !isAuthenticationMethodAllowed(response, policy, AuthenticationMethod.API_KEY)) {
            return false;
        }
        if (hasMultipleCredentials(request)) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "AUTH_UNAUTHORIZED", "ambiguous credentials");
            return false;
        }
        String bearerToken = resolveBearerToken(request);
        if (bearerToken != null) {
            AsyncJobWritebackTokenClassification classification = tokenClassifier.classify(bearerToken);
            if (classification == AsyncJobWritebackTokenClassification.INVALID) {
                writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "AUTH_UNAUTHORIZED", "invalid bearer token");
                return false;
            }
            AsyncJobWritebackTokenService writebackTokenService = asyncJobWritebackTokenService.getIfAvailable();
            if (classification == AsyncJobWritebackTokenClassification.DEDICATED
                    || writebackTokenService != null && writebackTokenService.supports(bearerToken, classification)) {
                return authenticateAsyncJobWriteback(response, policy, bearerToken, writebackTokenService);
            }
        }
        if (policy.publicApi() && !hasApplicationCredentials(request)) {
            return true;
        }
        SecurityContext context = authenticateOrWriteError(request, response);
        if (context == null) {
            return false;
        }
        if ((!policy.publicApi() || !policy.principalTypes().isEmpty())
                && !policy.principalTypes().contains(context.actor().actorType())) {
            writeError(
                    response,
                    HttpServletResponse.SC_FORBIDDEN,
                    "AUTH_PRINCIPAL_DENIED",
                    "principal type is not allowed"
            );
            return false;
        }
        if (!isAuthenticationMethodAllowed(response, policy, context.authMethod())) {
            return false;
        }
        SecurityContextHolder.setContext(context);

        RequireTenantType tenantTypeRequirement = policy.tenantType();
        if (tenantTypeRequirement != null
                && !List.of(tenantTypeRequirement.value()).contains(context.tenantContext().tenantType())) {
            SecurityContextHolder.clear();
            writeError(
                    response,
                    HttpServletResponse.SC_FORBIDDEN,
                    tenantTypeRequirement.errorCode(),
                    tenantTypeRequirement.message()
            );
            return false;
        }

        RequirePermission permission = policy.permission();
        if (permission == null) {
            return true;
        }
        AuthorizationPort port = authorizationPort.getIfAvailable();
        if (port == null) {
            SecurityContextHolder.clear();
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "AUTH_FORBIDDEN", "authorization service unavailable");
            return false;
        }
        PermissionDecision decision = port.authorize(context, new AuthorizationRequest(
                permission.permissionCode(),
                permission.resourceCode(),
                permission.scope(),
                context.tenantId()
        ));
        if (!decision.isAllowed()) {
            SecurityContextHolder.clear();
            writeError(response, HttpServletResponse.SC_FORBIDDEN, decision.errorCode(), decision.message());
            return false;
        }
        return true;
    }

    private SecurityContext authenticateOrWriteError(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {
        try {
            return authenticate(request);
        } catch (AuthTokenException ex) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "AUTH_UNAUTHORIZED", ex.getMessage());
            return null;
        } catch (ApplicationException ex) {
            writeError(response, statusFor(ex.errorType()), ex.errorCode(), ex.getMessage(), ex.details());
            return null;
        }
    }

    private boolean isAuthenticationMethodAllowed(
            HttpServletResponse response,
            EndpointSecurityPolicy policy,
            AuthenticationMethod method
    ) throws IOException {
        if (!policy.authenticationMethods().contains(method)) {
            writeError(
                    response,
                    HttpServletResponse.SC_FORBIDDEN,
                    "AUTH_FORBIDDEN",
                    "authentication method is not allowed"
            );
            return false;
        }
        return true;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler,
            Exception ex
    ) {
        clearRequestContexts();
    }

    private boolean authenticateAsyncJobWriteback(
            HttpServletResponse response,
            EndpointSecurityPolicy policy,
            String token,
            AsyncJobWritebackTokenService service
    ) throws IOException {
        if (service == null) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "AUTH_UNAUTHORIZED", "invalid async job writeback token");
            return false;
        }
        AsyncJobWritebackContext context;
        try {
            context = service.verify(token, clock.instant());
        } catch (RuntimeException exception) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "AUTH_UNAUTHORIZED", "invalid async job writeback token");
            return false;
        }
        if (policy.asyncJobWritebackOperation() == null) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "AUTH_FORBIDDEN", "async job writeback is not allowed");
            return false;
        }
        if (!context.allowedOperations().contains(policy.asyncJobWritebackOperation())) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "AUTH_FORBIDDEN", "async job writeback operation is not allowed");
            return false;
        }
        AsyncJobWritebackContextHolder.setContext(context);
        return true;
    }

    private static void clearRequestContexts() {
        try {
            SecurityContextHolder.clear();
        } finally {
            AsyncJobWritebackContextHolder.clearContext();
        }
    }

    private String resolveBearerToken(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = authorization.substring(BEARER_PREFIX.length()).trim();
        return token.isBlank() ? null : token;
    }

    private static boolean hasMultipleCredentials(HttpServletRequest request) {
        boolean hasAuthorization = request.getHeader(HttpHeaders.AUTHORIZATION) != null;
        boolean hasApiKey = request.getHeader(API_KEY_HEADER) != null;
        if (hasAuthorization && hasApiKey) {
            return true;
        }
        if (!hasAuthorization && !hasApiKey) {
            return false;
        }
        var values = request.getHeaders(hasAuthorization ? HttpHeaders.AUTHORIZATION : API_KEY_HEADER);
        if (values == null || !values.hasMoreElements()) {
            return false;
        }
        values.nextElement();
        return values.hasMoreElements();
    }

    private static boolean hasApplicationCredentials(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        return hasAuthenticationScheme(authorization, "Bearer")
                || hasAuthenticationScheme(authorization, "ApiKey")
                || request.getHeader(API_KEY_HEADER) != null;
    }

    private static boolean hasAuthenticationScheme(String authorization, String scheme) {
        if (authorization == null || !authorization.startsWith(scheme)) {
            return false;
        }
        return authorization.length() == scheme.length()
                || Character.isWhitespace(authorization.charAt(scheme.length()));
    }

    private SecurityContext authenticate(HttpServletRequest request) {
        String apiKey = resolveApiKey(request);
        if (apiKey != null) {
            ApiKeyApplicationService service = apiKeyApplicationService.getIfAvailable();
            if (service == null) {
                throw new ApplicationException(ErrorType.UNAUTHORIZED, "API_KEY_AUTH_FAILED", "api key service unavailable");
            }
            return service.authenticateApiKey(new AuthenticateApiKeyCommand(
                    apiKey,
                    ClientRequestAttributes.sourceIp(request)
            ));
        }

        String token = resolveBearerToken(request);
        if (token == null) {
            throw new ApplicationException(ErrorType.UNAUTHORIZED, "AUTH_UNAUTHORIZED", "missing bearer token");
        }
        AccessTokenClaims claims;
        if (token.indexOf('.') < 0) {
            var grant = authenticateGrant(token);
            if (grant.isPresent()) {
                return grant.get();
            }
            claims = tokenService.parse(token);
        } else {
            try {
                // Only a locally verified Access Token can skip the grant lookup.
                claims = tokenService.parse(token);
            } catch (AuthTokenException failure) {
                var grant = authenticateGrant(token);
                if (grant.isPresent()) {
                    return grant.get();
                }
                throw failure;
            }
        }
        RefreshSession session = requireActiveRefreshSession(claims);
        return rebuildBearerContext(claims, session);
    }

    private Optional<SecurityContext> authenticateGrant(String token) {
        GrantAuthenticationService service = grantAuthenticationService.getIfAvailable();
        return service == null ? Optional.empty() : service.tryAuthenticate(token);
    }

    private RefreshSession requireActiveRefreshSession(AccessTokenClaims claims) {
        RefreshSessionService service = refreshSessionService.getIfAvailable();
        if (service == null) {
            throw new ApplicationException(
                    ErrorType.UNAUTHORIZED,
                    "AUTH_SESSION_UNAVAILABLE",
                    "refresh session service unavailable"
            );
        }
        try {
            return service.requireActiveSession(claims.sessionId());
        } catch (RefreshSessionException ex) {
            throw new ApplicationException(ErrorType.UNAUTHORIZED, "AUTH_SESSION_REVOKED", ex.getMessage());
        }
    }

    private SecurityContext rebuildBearerContext(AccessTokenClaims claims, RefreshSession session) {
        if (!claimsMatchSession(claims, session)) {
            throw new ApplicationException(
                    ErrorType.UNAUTHORIZED,
                    "AUTH_SESSION_MISMATCH",
                    "refresh session does not match access token"
            );
        }
        RefreshPrincipalContextRegistry registry = principalContextRegistry.getIfAvailable();
        if (registry == null) {
            throw new ApplicationException(ErrorType.UNAUTHORIZED, "AUTH_UNAUTHORIZED", "authentication context resolver unavailable");
        }
        try {
            SecurityContext context = registry.resolve(
                    session.principal(),
                    new AppContext(claims.appId(), claims.appCode(), claims.appCode(), 0L));
            refreshSessionService.getIfAvailable().requireCurrentContextAuthority(session, context);
            ensureRebuiltContextMatchesClaims(context, claims);
            return context.withSessionId(claims.sessionId());
        } catch (RefreshSessionException | IllegalArgumentException ex) {
            throw new ApplicationException(ErrorType.UNAUTHORIZED, "AUTH_UNAUTHORIZED", "authentication context cannot be rebuilt");
        }
    }

    private void ensureRebuiltContextMatchesClaims(SecurityContext context, AccessTokenClaims claims) {
        if (!Objects.equals(context.appId(), claims.appId())
                || !Objects.equals(context.appCode(), claims.appCode())
                || !Objects.equals(context.tenantId(), claims.tenantId())
                || !Objects.equals(context.actor().actorType(), claims.principalType())
                || !Objects.equals(context.actor().actorId(), claims.principalId())) {
            throw new ApplicationException(
                    ErrorType.UNAUTHORIZED,
                    "AUTH_SESSION_MISMATCH",
                    "rebuilt security context does not match access token"
            );
        }
    }

    private static boolean claimsMatchSession(AccessTokenClaims claims, RefreshSession session) {
        return Objects.equals(session.id(), claims.sessionId())
                && Objects.equals(session.appId(), claims.appId())
                && Objects.equals(session.tenantId(), claims.tenantId())
                && session.principalType() == claims.principalType()
                && Objects.equals(session.principalId(), claims.principalId());
    }

    private String resolveApiKey(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.startsWith(API_KEY_PREFIX)) {
            String apiKey = authorization.substring(API_KEY_PREFIX.length()).trim();
            return apiKey.isBlank() ? null : apiKey;
        }
        String apiKey = request.getHeader(API_KEY_HEADER);
        if (apiKey == null || apiKey.isBlank()) {
            return null;
        }
        return apiKey.trim();
    }

    private void writeError(HttpServletResponse response, int status, String code, String message) throws IOException {
        writeError(response, status, code, message, Map.of());
    }

    private void writeError(
            HttpServletResponse response,
            int status,
            String code,
            String message,
            Map<String, Object> details
    ) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), WebResponse.failure(code, message, details));
    }

    private static int statusFor(ErrorType errorType) {
        return switch (errorType) {
            case UNAUTHORIZED -> HttpServletResponse.SC_UNAUTHORIZED;
            case FORBIDDEN -> HttpServletResponse.SC_FORBIDDEN;
            case NOT_FOUND -> HttpServletResponse.SC_NOT_FOUND;
            case CONFLICT -> HttpServletResponse.SC_CONFLICT;
            case BAD_REQUEST -> HttpServletResponse.SC_BAD_REQUEST;
            default -> HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
        };
    }

}
