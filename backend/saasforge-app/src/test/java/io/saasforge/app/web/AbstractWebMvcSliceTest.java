package io.saasforge.app.web;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.auth.config.AuthConfiguration;
import io.saasforge.app.auth.adapter.IamRefreshPrincipalContextResolver;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.web.config.AuthWebMvcConfiguration;
import io.saasforge.app.web.config.WebJsonConfiguration;
import io.saasforge.app.web.exception.GlobalExceptionHandler;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.authsession.application.RefreshSessionFailure;
import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.authsession.port.RefreshPrincipalContextResolver;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshSessionStatus;
import io.saasforge.iam.application.ApiKeyApplicationService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

@Import({
        AuthConfiguration.class,
        io.saasforge.app.auth.config.SysUserLoginConfiguration.class,
        AuthWebMvcConfiguration.class,
        WebJsonConfiguration.class,
        GlobalExceptionHandler.class,
        AbstractWebMvcSliceTest.DefaultRefreshSessionConfiguration.class
})
public abstract class AbstractWebMvcSliceTest {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected AuthTokenService tokenService;

    @Autowired
    protected ObjectMapper objectMapper;

    @MockitoBean
    protected IamAuthenticationService authenticationService;

    @MockitoBean
    protected AuthorizationPort authorizationPort;

    @MockitoBean
    protected ApiKeyApplicationService apiKeyApplicationService;

    @Autowired
    protected RefreshSessionService refreshSessionService;

    @Autowired
    private Clock clock;

    @Autowired
    private TestBearerContexts bearerContexts;

    private long nextSessionId;

    @BeforeEach
    void allowAuthorization() {
        nextSessionId = 9001L;
        bearerContexts.clear();
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.allowed());
    }

    protected String bearer() {
        return bearer(adminContext());
    }

    protected String bearer(SecurityContext context) {
        return "Bearer " + token(context);
    }

    protected String token(SecurityContext context) {
        return token(context, true);
    }

    protected String tokenWithoutContextResolver(SecurityContext context) {
        return token(context, false);
    }

    protected void registerTestBearerContext(SecurityContext context) {
        bearerContexts.register(context);
    }

    private String token(SecurityContext context, boolean registerContext) {
        SecurityContext tokenContext = context.withSessionId(nextSessionId++);
        stubBearerContext(tokenContext, registerContext);
        return tokenService.issueToken(tokenContext).accessToken();
    }

    protected static SecurityContext adminContext() {
        return context(PrincipalType.SYS_USER, 1001L, "admin", AuthenticationMethod.BEARER, "trace-admin");
    }

    protected static SecurityContext customerContext() {
        return context(PrincipalType.CUSTOMER, 2001L, "customer", AuthenticationMethod.BEARER, "trace-customer");
    }

    protected static SecurityContext apiKeyContext() {
        return context(PrincipalType.SYS_USER, 1001L, "admin", AuthenticationMethod.API_KEY, "trace-api-key");
    }

    protected static SecurityContext context(
            PrincipalType principalType,
            Long principalId,
            String displayName,
            AuthenticationMethod authenticationMethod,
            String traceId
    ) {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "PLATFORM", "Tenant 1", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(principalType, principalId, displayName, principalType == io.saasforge.security.PrincipalType.SYS_USER ? "INTERNAL" : null),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.of(new SecurityDataScope("test", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                traceId,
                authenticationMethod
        );
    }

    private void stubBearerContext(SecurityContext context, boolean registerContext) {
        if (registerContext) {
            registerTestBearerContext(context);
        }
        if (mockingDetails(refreshSessionService).isMock()) {
            RefreshSession activeSession = activeRefreshSession(context);
            when(refreshSessionService.requireActiveSession(context.sessionId()))
                    .thenReturn(activeSession);
        }
        if (context.actor().actorType() == PrincipalType.SYS_USER
                && mockingDetails(authenticationService).isMock()) {
            when(authenticationService.createSecurityContext(
                    org.mockito.ArgumentMatchers.eq(context.actor().actorId()),
                    org.mockito.ArgumentMatchers.eq(context.tenantId()),
                    org.mockito.ArgumentMatchers.argThat(app -> app != null
                            && context.appId().equals(app.appId())
                            && context.appCode().equals(app.appCode()))
            )).thenReturn(context);
        }
    }

    private RefreshSession activeRefreshSession(SecurityContext context) {
        Instant now = clock.instant();
        RefreshClientType clientType = context.actor().actorType() == PrincipalType.CUSTOMER
                ? RefreshClientType.MINIAPP
                : RefreshClientType.ADMIN_WEB;
        String clientCode = clientType == RefreshClientType.MINIAPP ? "app-a-miniapp" : "platform-admin-web";
        return new RefreshSession(
                context.sessionId(),
                context.tenantId(),
                context.appId(),
                context.actor().actorType(),
                context.actor().actorId(),
                clientType,
                clientCode,
                RefreshSessionStatus.ACTIVE,
                now.plusSeconds(3600),
                now.plusSeconds(1800),
                now.minusSeconds(60),
                null,
                null,
                null,
                now.minusSeconds(120),
                now.minusSeconds(60),
                0L, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        );
    }

    @TestConfiguration
    static class DefaultRefreshSessionConfiguration {

        @Bean
        TestBearerContexts testBearerContexts() {
            return new TestBearerContexts();
        }

        @Bean
        AppContextResolver sliceAppContextResolver(TestBearerContexts contexts) {
            return contexts::requireAppContext;
        }

        @Bean
        IamRefreshPrincipalContextResolver iamRefreshPrincipalContextResolver(IamAuthenticationService authentication) {
            return new IamRefreshPrincipalContextResolver(authentication);
        }

        @Bean
        RefreshPrincipalContextResolver sliceCustomerContextResolver(TestBearerContexts contexts) {
            return new RefreshPrincipalContextResolver() {
                @Override
                public PrincipalType principalType() {
                    return PrincipalType.CUSTOMER;
                }

                @Override
                public SecurityContext resolve(RefreshSessionPrincipal principal, AppContext appContext) {
                    return contexts.requireCustomerContext(principal, appContext);
                }
            };
        }

        @Bean
        @ConditionalOnMissingBean(RefreshSessionService.class)
        RefreshSessionService defaultRefreshSessionService() {
            return org.mockito.Mockito.mock(RefreshSessionService.class);
        }
    }

    static final class TestBearerContexts {
        private final Map<ContextKey, SecurityContext> issuedContexts = new ConcurrentHashMap<>();
        private final Map<Long, AppContext> trustedApps = new ConcurrentHashMap<>();

        void clear() {
            issuedContexts.clear();
            trustedApps.clear();
            trustedApps.put(1L, new AppContext(1L, "app-one", "App One", 0L));
        }

        void register(SecurityContext context) {
            issuedContexts.put(new ContextKey(context.tenantId(), context.appId(),
                    context.actor().actorType(), context.actor().actorId()), context);
            trustedApps.put(context.appId(), context.appContext());
        }

        AppContext requireAppContext(Long appId) {
            AppContext app = trustedApps.get(appId);
            if (app == null) {
                throw new IllegalArgumentException("test App is not registered");
            }
            return app;
        }

        SecurityContext requireCustomerContext(RefreshSessionPrincipal principal, AppContext app) {
            SecurityContext context = issuedContexts.get(new ContextKey(principal.tenantId(), principal.appId(),
                    PrincipalType.CUSTOMER, principal.principalId()));
            if (principal.principalType() != PrincipalType.CUSTOMER || context == null
                    || !requireAppContext(principal.appId()).appCode().equals(app.appCode())) {
                throw new RefreshSessionException(RefreshSessionFailure.INVALID, "test customer context is not registered");
            }
            return context;
        }

        private record ContextKey(Long tenantId, Long appId, PrincipalType type, Long id) {
        }
    }
}
