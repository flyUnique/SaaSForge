package io.saasforge.app.web.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.web.security.AuthenticationInterceptor;
import io.saasforge.app.web.security.EndpointSecurityPolicyResolver;
import io.saasforge.asynctask.adapter.security.CompactAsyncJobWritebackTokenClassifier;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassifier;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.iam.application.ApiKeyApplicationService;
import io.saasforge.authsession.application.RefreshPrincipalContextRegistry;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.verification.application.GrantAuthenticationService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Clock;

@Configuration
public class AuthWebMvcConfiguration implements WebMvcConfigurer {

    private final AuthenticationInterceptor authenticationInterceptor;

    public AuthWebMvcConfiguration(
            AuthTokenService tokenService,
            ObjectProvider<ApiKeyApplicationService> apiKeyApplicationService,
            ObjectProvider<RefreshPrincipalContextRegistry> principalContextRegistry,
            ObjectProvider<AuthorizationPort> authorizationPort,
            ObjectProvider<AsyncJobWritebackTokenService> asyncJobWritebackTokenService,
            ObjectProvider<AsyncJobWritebackTokenClassifier> asyncJobWritebackTokenClassifier,
            ObjectProvider<RefreshSessionService> refreshSessionService,
            ObjectProvider<GrantAuthenticationService> grantAuthenticationService,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.authenticationInterceptor = new AuthenticationInterceptor(
                tokenService,
                apiKeyApplicationService,
                principalContextRegistry,
                authorizationPort,
                asyncJobWritebackTokenService,
                refreshSessionService,
                grantAuthenticationService,
                objectMapper,
                asyncJobWritebackTokenClassifier.getIfAvailable(
                        () -> new CompactAsyncJobWritebackTokenClassifier(objectMapper)
                ),
                clock,
                new EndpointSecurityPolicyResolver()
        );
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authenticationInterceptor)
                .addPathPatterns("/api/v1/**");
    }
}
