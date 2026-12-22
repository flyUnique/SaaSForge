package io.saasforge.credential.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.OAuthAuthorizationService;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthAttemptRepository;
import io.saasforge.credential.port.oauth.OAuthInitiatorAuthorizationPort;
import io.saasforge.credential.port.oauth.OAuthOperationJobPort;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = CredentialPersistenceAutoConfiguration.class, before = CredentialRuntimeAutoConfiguration.class)
@EnableConfigurationProperties(CredentialProperties.class)
@ConditionalOnBean({CredentialRepository.class, OAuthRepository.class, OAuthAttemptRepository.class, CredentialUnitOfWork.class})
public class CredentialOAuthAuthorizationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(OAuthBrowserPolicy.class)
    public OAuthBrowserPolicy oauthBrowserPolicy(CredentialProperties properties) {
        try { return new OAuthBrowserPolicy(properties.oauth().publicOrigin(), properties.oauth().queryLoggingSanitized()); }
        catch (RuntimeException invalid) { throw new IllegalArgumentException("OAUTH_BROWSER_CONFIGURATION_INVALID"); }
    }
    @Bean
    @ConditionalOnMissingBean(OAuthInitiatorAuthorizationPort.class)
    public OAuthInitiatorAuthorizationPort unavailableOAuthInitiator() {
        return new OAuthInitiatorAuthorizationPort() {
            @Override public SecurityContext authorizeStart(SecurityContext context, String origin) { throw unavailable(); }
            @Override public SecurityContext authorizeStatus(SecurityContext context) { throw unavailable(); }
            @Override public SecurityContext restore(OAuthAuthorizationAttempt attempt) { throw unavailable(); }
            private CredentialException unavailable() { return new CredentialException(ErrorType.FORBIDDEN, "OAUTH_INITIATOR_AUTHORITY_UNAVAILABLE"); }
        };
    }
    @Bean
    @ConditionalOnMissingBean(OAuthAuthorizationService.class)
    public OAuthAuthorizationService oauthAuthorizationService(CredentialRepository records, OAuthRepository oauth, OAuthAttemptRepository attempts,
            CredentialCipherPort cipher, CredentialMaterialCodec codec, OAuthInitiatorAuthorizationPort initiators, OAuthBrowserPolicy browser,
            OAuthOperationJobPort jobs, CredentialUnitOfWork transactions, ObjectProvider<Clock> clocks, io.saasforge.credential.core.service.OAuthTlsSupport tls) {
        return new OAuthAuthorizationService(records, oauth, attempts, cipher, codec, initiators, browser, jobs, transactions,
                MybatisPlusIdGenerator::nextId, clocks.getIfAvailable(Clock::systemUTC), tls);
    }
}
