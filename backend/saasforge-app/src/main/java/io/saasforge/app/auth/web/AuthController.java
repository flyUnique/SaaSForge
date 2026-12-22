package io.saasforge.app.auth.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.auth.client.ClientRequestOrigin;
import io.saasforge.app.auth.external.ExternalLoginProviderRegistry;
import io.saasforge.app.auth.otp.AdminOtpLoginResult;
import io.saasforge.app.auth.otp.OtpLoginApplicationService;
import io.saasforge.app.auth.otp.OtpLoginCodeCommand;
import io.saasforge.app.auth.otp.OtpLoginVerificationCommand;
import io.saasforge.app.auth.otp.OtpLoginVerificationResult;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.auth.token.IssuedAuthToken;
import io.saasforge.app.auth.token.IssuedTenantSelectionToken;
import io.saasforge.app.auth.token.TenantSelectionClaims;
import io.saasforge.app.auth.token.TenantSelectionTokenService;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.PublicApi;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.ClientRequestAttributes;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.IssuedRefreshSession;
import io.saasforge.authsession.application.RefreshAccessTokenCommand;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.authsession.application.RefreshSessionFailure;
import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.authsession.application.RefreshPrincipalContextRegistry;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.ChangeOwnPasswordCommand;
import io.saasforge.iam.application.AuthenticatedIamIdentity;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.LoginCommand;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityPrincipal;
import io.saasforge.security.TenantContext;
import io.saasforge.security.TenantIds;
import io.saasforge.security.TraceContext;
import io.saasforge.verification.domain.VerificationChannel;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/auth")
@RequirePrincipal(PrincipalType.SYS_USER)
public class AuthController {

    private static final Set<RefreshClientType> SYS_USER_WEB_CLIENT_TYPES = Set.of(
            RefreshClientType.ADMIN_WEB,
            RefreshClientType.BUSINESS_WEB
    );

    private final io.saasforge.app.auth.application.SysUserLoginIssuanceService loginIssuance;
    private final IamAuthenticationService authenticationService;
    private final AuthTokenService tokenService;
    private final TenantSelectionTokenService selectionTokenService;
    private final ObjectProvider<OtpLoginApplicationService> otpLoginApplicationService;
    private final ObjectProvider<RefreshSessionService> refreshSessionService;
    private final ObjectProvider<ExternalLoginProviderRegistry> externalLoginProviders;
    private final AppClientResolver appClientResolver;
    private final ObjectProvider<RefreshPrincipalContextRegistry> principalContextRegistry;

    public AuthController(
            io.saasforge.app.auth.application.SysUserLoginIssuanceService loginIssuance,
            IamAuthenticationService authenticationService,
            AuthTokenService tokenService,
            TenantSelectionTokenService selectionTokenService,
            ObjectProvider<OtpLoginApplicationService> otpLoginApplicationService,
            ObjectProvider<RefreshSessionService> refreshSessionService,
            ObjectProvider<ExternalLoginProviderRegistry> externalLoginProviders,
            AppClientResolver appClientResolver,
            ObjectProvider<RefreshPrincipalContextRegistry> principalContextRegistry
    ) {
        this.loginIssuance = loginIssuance;
        this.authenticationService = authenticationService;
        this.tokenService = tokenService;
        this.selectionTokenService = selectionTokenService;
        this.otpLoginApplicationService = otpLoginApplicationService;
        this.refreshSessionService = refreshSessionService;
        this.externalLoginProviders = externalLoginProviders;
        this.appClientResolver = appClientResolver;
        this.principalContextRegistry = principalContextRegistry;
    }

    @PostMapping("/login")
    @PublicApi
    public WebResponse<LoginResponse> login(@RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        AppClientContext appClient = resolveAdminClient(request.clientCode(), httpRequest);
        AuthenticatedIamIdentity identity = authenticationService.authenticateCredentials(
                new LoginCommand(request.account(), request.password()), appClient.appContext().appId()
        );
        return WebResponse.success(LoginResponse.from(loginIssuance.complete(identity.userId(), appClient,
                io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication(), null)));
    }

    @PostMapping("/login-verifications")
    @PublicApi
    public WebResponse<LoginVerificationResponse> createLoginVerification(
            @RequestBody LoginVerificationRequest request,
            HttpServletRequest httpRequest
    ) {
        AppClientContext appClient = resolveAdminClient(request.clientCode(), httpRequest);
        OtpLoginVerificationResult result = requireOtpLoginApplicationService().startAdminLoginVerification(
                new OtpLoginVerificationCommand(
                        otpEntrance(appClient),
                        appClient.appContext(),
                        appClient.clientCode(),
                        appClient.refreshClientType(),
                        request.account(),
                        request.channel(),
                        ClientRequestAttributes.sourceIp(httpRequest),
                        ClientRequestAttributes.deviceId(httpRequest, request.deviceId())
                )
        );
        return WebResponse.success(LoginVerificationResponse.from(result));
    }

    @PostMapping("/otp-login")
    @PublicApi
    public WebResponse<LoginResponse> otpLogin(@RequestBody OtpLoginRequest request, HttpServletRequest httpRequest) {
        AppClientContext appClient = resolveAdminClient(request.clientCode(), httpRequest);
        AdminOtpLoginResult result = requireOtpLoginApplicationService().completeAdminOtpLogin(new OtpLoginCodeCommand(
                otpEntrance(appClient), appClient.appContext(), appClient.clientCode(), appClient.refreshClientType(),
                request.loginAttemptToken(), request.code()
        ));
        return WebResponse.success(LoginResponse.from(result));
    }

    @PostMapping("/tenant-selection")
    @PublicApi
    public WebResponse<LoginResponse> selectTenant(@RequestBody TenantSelectionRequest request, HttpServletRequest httpRequest) {
        AppClientContext appClient = resolveAdminClient(request.clientCode(), httpRequest);
        TenantSelectionClaims claims = selectionTokenService.parse(request.selectionToken());
        return WebResponse.success(LoginResponse.from(loginIssuance.select(claims, appClient, request.tenantId())));
    }

    @GetMapping("/tenants")
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    public WebResponse<List<TenantContext>> tenants() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(authenticationService.availableTenants(
                context.actor().actorId(),
                context.appId()
        ));
    }

    @PutMapping("/tenant")
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    public WebResponse<LoginResponse> switchTenant(@RequestBody SwitchTenantRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        SecurityContext targetContext = authenticationService.createSecurityContext(
                context.actor().actorId(),
                request.tenantId(),
                context.appContext()
        );
        if (context.sessionId() == null) {
            throw new ApplicationException(
                    ErrorType.UNAUTHORIZED,
                    "AUTH_SESSION_REQUIRED",
                    "active refresh session is required"
            );
        }
        RefreshSession activeSession = requireRefreshSessionService().requireActiveSession(context.sessionId());
        IssuedRefreshSession refreshSession = requireRefreshSessionService().rotateSession(
                context.sessionId(),
                targetContext,
                activeSession.clientType(),
                activeSession.clientCode()
        );
        return issueTokenResponse(refreshSession);
    }

    @PostMapping("/refresh")
    @PublicApi
    public WebResponse<LoginResponse> refreshToken(@RequestBody RefreshTokenRequest request, HttpServletRequest httpRequest) {
        AppClientContext appClient = resolveSessionClient(request.clientCode(), httpRequest);
        try {
            IssuedRefreshSession refreshSession = requireRefreshSessionService().refresh(new RefreshAccessTokenCommand(
                    request.refreshToken(),
                    appClient.refreshClientType(),
                    appClient.clientCode(),
                    principal -> createRefreshContext(principal, appClient.appContext())
            ));
            return issueTokenResponse(refreshSession);
        } catch (RefreshSessionException ex) {
            throw refreshFailure(ex);
        }
    }

    @PostMapping("/logout")
    @PublicApi
    public WebResponse<Void> logout(@RequestBody(required = false) LogoutRequest request, HttpServletRequest httpRequest) {
        if (request != null) {
            AppClientContext appClient = resolveSessionClient(
                    request.clientCode(), httpRequest
            );
            try {
                requireRefreshSessionService().revokeByRefreshToken(
                        request.refreshToken(), appClient.refreshClientType(), appClient.clientCode(), "LOGOUT"
                );
            } catch (RefreshSessionException ex) {
                throw refreshFailure(ex);
            }
        }
        return WebResponse.success(null);
    }

    @GetMapping("/bootstrap")
    @PublicApi
    public WebResponse<AuthBootstrapResponse> bootstrap(
            @RequestParam(required = false) String clientCode,
            HttpServletRequest request
    ) {
        AppClientContext appClient = appClientResolver.resolve(
                clientCode,
                (RefreshClientType) null,
                ClientRequestOrigin.resolve(request)
        );
        var registry = externalLoginProviders.getIfAvailable();
        var providers = registry == null ? List.<AuthBootstrapResponse.ExternalLoginProvider>of()
                : registry.available(appClient).stream()
                .map(provider -> new AuthBootstrapResponse.ExternalLoginProvider(provider.code(), provider.displayName(),
                        provider.loginEntries(appClient).stream()
                                .map(entry -> new AuthBootstrapResponse.ExternalLoginEntry(entry.code(), entry.displayName(), entry.tenantCode()))
                                .toList()))
                .toList();
        return WebResponse.success(AuthBootstrapResponse.from(appClient, providers));
    }

    @GetMapping("/me")
    @AllowAuthenticationMethods({AuthenticationMethod.BEARER, AuthenticationMethod.API_KEY})
    public WebResponse<SecurityContextResponse> me() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(SecurityContextResponse.from(context));
    }

    @PutMapping("/password")
    public WebResponse<Void> changePassword(@RequestBody ChangePasswordRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        authenticationService.changeOwnPassword(new ChangeOwnPasswordCommand(
                context.actor().actorId(),
                request.currentPassword(),
                request.newPassword()
        ));
        return WebResponse.success(null);
    }

    private WebResponse<LoginResponse> issueTokenResponse(SecurityContext context, AppClientContext appClient) {
        IssuedRefreshSession refreshSession = requireRefreshSessionService().create(new CreateRefreshSessionCommand(
                context,
                appClient.refreshClientType(),
                appClient.clientCode(), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));
        return issueTokenResponse(refreshSession);
    }

    private WebResponse<LoginResponse> issueTokenResponse(IssuedRefreshSession refreshSession) {
        SecurityContext tokenContext = refreshSession.context().withSessionId(refreshSession.sessionId());
        IssuedAuthToken token = tokenService.issueToken(tokenContext);
        return WebResponse.success(LoginResponse.authenticated(token, refreshSession));
    }

    private SecurityContext createRefreshContext(RefreshSessionPrincipal principal, AppContext appContext) {
        RefreshPrincipalContextRegistry registry = principalContextRegistry.getIfAvailable();
        if (registry == null) {
            throw new RefreshSessionException(RefreshSessionFailure.INVALID, "authentication context resolver unavailable");
        }
        return registry.resolve(principal, appContext);
    }

    private AppClientContext resolveSessionClient(String clientCode, HttpServletRequest request) {
        return appClientResolver.resolve(clientCode, Set.of(RefreshClientType.values()), ClientRequestOrigin.resolve(request));
    }

    private static SecurityContext otpEntrance(AppClientContext appClient) {
        String traceId = TraceContext.currentTraceId();
        String requestSource = traceId == null || traceId.isBlank()
                ? "otp:" + appClient.clientCode()
                : traceId;
        return SecurityContext.anonymousRequest(
                new TenantContext(TenantIds.DEFAULT_ADMIN_TENANT_ID, "admin", "ADMIN", "Admin", 0L),
                appClient.appContext(),
                traceId,
                requestSource,
                Set.of()
        );
    }

    private AppClientContext resolveAdminClient(String clientCode, HttpServletRequest request) {
        return appClientResolver.resolve(
                clientCode,
                SYS_USER_WEB_CLIENT_TYPES,
                ClientRequestOrigin.resolve(request)
        );
    }

    private ApplicationException refreshFailure(RefreshSessionException exception) {
        String code = switch (exception.failure()) {
            case EXPIRED -> "AUTH_REFRESH_EXPIRED";
            case REUSED -> "AUTH_REFRESH_REUSED";
            default -> "AUTH_REFRESH_FAILED";
        };
        return new ApplicationException(ErrorType.UNAUTHORIZED, code, exception.getMessage());
    }

    private OtpLoginApplicationService requireOtpLoginApplicationService() {
        return FeatureAvailability.require(
                otpLoginApplicationService,
                "OTP_LOGIN_UNAVAILABLE",
                "OTP login service unavailable"
        );
    }

    private RefreshSessionService requireRefreshSessionService() {
        RefreshSessionService service = refreshSessionService.getIfAvailable();
        if (service == null) {
            throw new ApplicationException(
                    ErrorType.INTERNAL,
                    "AUTH_REFRESH_UNAVAILABLE",
                    "refresh session service unavailable"
            );
        }
        return service;
    }

    public record LoginRequest(
            String account,
            String password,
            String clientCode
    ) {
        public LoginRequest {
            if (account == null || account.isBlank()) {
                throw new IllegalArgumentException("account must not be blank");
            }
            if (password == null || password.isBlank()) {
                throw new IllegalArgumentException("password must not be blank");
            }
        }
    }

    public record LoginVerificationRequest(String account, VerificationChannel channel, String deviceId, String clientCode) {
        public LoginVerificationRequest {
            if (account == null || account.isBlank()) {
                throw new IllegalArgumentException("account must not be blank");
            }
            if (channel == null) {
                throw new IllegalArgumentException("channel must not be null");
            }
        }
    }

    public record OtpLoginRequest(String loginAttemptToken, String code, String clientCode) {
        public OtpLoginRequest {
            if (loginAttemptToken == null || loginAttemptToken.isBlank()) {
                throw new IllegalArgumentException("loginAttemptToken must not be blank");
            }
            if (code == null || code.isBlank()) {
                throw new IllegalArgumentException("code must not be blank");
            }
        }
    }

    public record LoginVerificationResponse(
            String loginAttemptToken,
            String recipientMask,
            Instant expiresAt
    ) {
        private static LoginVerificationResponse from(OtpLoginVerificationResult result) {
            return new LoginVerificationResponse(
                    result.loginAttemptToken(), result.recipientMask(), result.expiresAt()
            );
        }
    }

    public record TenantSelectionRequest(
            String selectionToken,
            Long tenantId,
            String clientCode
    ) {
        public TenantSelectionRequest {
            if (selectionToken == null || selectionToken.isBlank()) {
                throw new IllegalArgumentException("selectionToken must not be blank");
            }
            if (tenantId == null) {
                throw new IllegalArgumentException("tenantId must not be null");
            }
        }
    }

    public record SwitchTenantRequest(Long tenantId) {
        public SwitchTenantRequest {
            if (tenantId == null) {
                throw new IllegalArgumentException("tenantId must not be null");
            }
        }
    }

    public record ChangePasswordRequest(
            String currentPassword,
            String newPassword
    ) {
        public ChangePasswordRequest {
            if (currentPassword == null || currentPassword.isBlank()) {
                throw new IllegalArgumentException("currentPassword must not be blank");
            }
            if (newPassword == null || newPassword.isBlank()) {
                throw new IllegalArgumentException("newPassword must not be blank");
            }
        }
    }

    public record RefreshTokenRequest(String refreshToken, String clientCode) {
        public RefreshTokenRequest {
            if (refreshToken == null || refreshToken.isBlank()) {
                throw new IllegalArgumentException("refreshToken must not be blank");
            }
        }
    }

    public record LogoutRequest(String refreshToken, String clientCode) {
    }

    public record AuthBootstrapResponse(
            App app,
            Client client,
            Map<String, Object> config,
            List<ExternalLoginProvider> externalLoginProviders
    ) {
        private static AuthBootstrapResponse from(AppClientContext appClient, List<ExternalLoginProvider> providers) {
            AppContext appContext = appClient.appContext();
            return new AuthBootstrapResponse(
                    new App(appContext.appId(), appContext.appCode(), appContext.appName()),
                    new Client(appClient.clientCode(), appClient.refreshClientType()),
                    appClient.config(), providers
            );
        }

        public record ExternalLoginProvider(String code, String displayName, List<ExternalLoginEntry> entries) { }

        public record ExternalLoginEntry(String code, String displayName, String tenantCode) { }

        public record App(Long appId, String appCode, String appName) {
        }

        public record Client(String clientCode, RefreshClientType clientType) {
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LoginResponse(
            LoginStatus status,
            String tokenType,
            String accessToken,
            String selectionToken,
            Instant selectionTokenExpiresAt,
            Instant accessTokenExpiresAt,
            String refreshToken,
            Instant refreshTokenExpiresAt,
            Long sessionId,
            List<TenantContext> tenants
    ) {
        private static LoginResponse authenticated(
                IssuedAuthToken token,
                IssuedRefreshSession refreshSession
        ) {
            return new LoginResponse(
                    LoginStatus.AUTHENTICATED,
                    token.tokenType(),
                    token.accessToken(),
                    null,
                    null,
                    token.expiresAt(),
                    refreshSession.refreshToken(),
                    refreshSession.refreshTokenExpiresAt(),
                    refreshSession.sessionId(),
                    null
            );
        }

        private static LoginResponse selectionRequired(
                IssuedTenantSelectionToken token,
                List<TenantContext> tenants
        ) {
            return new LoginResponse(
                    LoginStatus.TENANT_SELECTION_REQUIRED,
                    token.tokenType(),
                    null,
                    token.selectionToken(),
                    token.expiresAt(),
                    null,
                    null,
                    null,
                    null,
                    tenants
            );
        }

        public static LoginResponse from(io.saasforge.app.auth.application.AdminLoginOutcome result) {
            return switch (result.status()) {
                case AUTHENTICATED -> authenticated(result.authToken(), result.refreshSession());
                case TENANT_SELECTION_REQUIRED -> selectionRequired(result.selectionToken(), result.tenants());
            };
        }

        private static LoginResponse from(AdminOtpLoginResult result) {
            return switch (result.status()) {
                case AUTHENTICATED -> authenticated(result.authToken(), result.refreshSession());
                case TENANT_SELECTION_REQUIRED -> selectionRequired(result.selectionToken(), result.tenants());
            };
        }
    }

    public enum LoginStatus {
        AUTHENTICATED,
        TENANT_SELECTION_REQUIRED
    }

    public record SecurityContextResponse(
            TenantContext tenant,
            AppContext app,
            SecurityPrincipal principal,
            Set<String> roleCodes,
            Set<String> permissionCodes,
            List<SecurityDataScope> dataScopes,
            Long primaryOrgId,
            Set<Long> orgIds,
            Set<Long> positionIds,
            String traceId,
            AuthenticationMethod authMethod
    ) {
        private static SecurityContextResponse from(SecurityContext context) {
            return new SecurityContextResponse(
                    context.tenantContext(),
                    context.appContext(),
                    new SecurityPrincipal(context.actor().actorType(), context.actor().actorId(), context.actor().displayName(), context.actor().userType()),
                    context.roleCodes(),
                    context.permissionCodes(),
                    context.dataScopes(),
                    context.primaryOrgId(),
                    context.orgIds(),
                    context.positionIds(),
                    context.traceId(),
                    context.authMethod()
            );
        }
    }
}
