package io.saasforge.app.auth.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.auth.token.AuthProperties;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.auth.token.TenantSelectionTokenService;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.auth.client.AuthClientProperties;
import io.saasforge.app.auth.client.ClientOriginValidator;
import io.saasforge.app.auth.otp.LoginAttemptTokenService;
import io.saasforge.app.auth.otp.OtpLoginApplicationService;
import io.saasforge.app.web.security.TraceContextFilter;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.application.RefreshPrincipalContextRegistry;
import io.saasforge.authsession.port.RefreshPrincipalContextResolver;
import io.saasforge.app.auth.adapter.IamRefreshPrincipalContextResolver;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.verification.application.VerificationApplicationService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = IamPersistenceAutoConfiguration.class)
@EnableConfigurationProperties({AuthProperties.class, AuthClientProperties.class})
public class AuthConfiguration {

    @Bean
    @ConditionalOnBean(IamAuthenticationService.class)
    @ConditionalOnMissingBean(name = "iamRefreshPrincipalContextResolver")
    public RefreshPrincipalContextResolver iamRefreshPrincipalContextResolver(IamAuthenticationService authentication) {
        return new IamRefreshPrincipalContextResolver(authentication);
    }

    @Bean
    @ConditionalOnMissingBean(RefreshPrincipalContextRegistry.class)
    public RefreshPrincipalContextRegistry refreshPrincipalContextRegistry(List<RefreshPrincipalContextResolver> resolvers) {
        return new RefreshPrincipalContextRegistry(resolvers);
    }

    @Bean
    @ConditionalOnMissingBean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    public AuthTokenService authTokenService(ObjectMapper objectMapper, AuthProperties properties, Clock clock) {
        return new AuthTokenService(objectMapper, properties, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public TenantSelectionTokenService tenantSelectionTokenService(
            ObjectMapper objectMapper,
            AuthProperties properties,
            Clock clock
    ) {
        return new TenantSelectionTokenService(objectMapper, properties, clock);
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.auth", name = "otp-login-secret")
    @ConditionalOnMissingBean
    public LoginAttemptTokenService loginAttemptTokenService(
            AuthProperties properties,
            Clock clock
    ) {
        return new LoginAttemptTokenService(properties.otpLoginSecret(), clock);
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.auth", name = "otp-login-secret")
    @ConditionalOnMissingBean
    public OtpLoginApplicationService otpLoginApplicationService(
            VerificationApplicationService verificationApplicationService,
            IamAuthenticationService iamAuthenticationService,
            LoginAttemptTokenService loginAttemptTokenService,
            AuthTokenService authTokenService,
            TenantSelectionTokenService tenantSelectionTokenService,
            RefreshSessionService refreshSessionService,
            Clock clock
    ) {
        return new OtpLoginApplicationService(
                verificationApplicationService,
                iamAuthenticationService,
                loginAttemptTokenService,
                authTokenService,
                tenantSelectionTokenService,
                refreshSessionService,
                clock
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public ClientOriginValidator clientOriginValidator() {
        return new ClientOriginValidator();
    }

    @Bean
    @ConditionalOnBean({IamAppClientRepository.class, ObjectMapper.class})
    @ConditionalOnMissingBean
    public AppClientResolver appClientResolver(
            IamAppClientRepository repository,
            AuthClientProperties properties,
            ClientOriginValidator originValidator,
            ObjectMapper objectMapper
    ) {
        return new AppClientResolver(repository, properties, originValidator, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public TraceContextFilter traceContextFilter() {
        return new TraceContextFilter();
    }
}
