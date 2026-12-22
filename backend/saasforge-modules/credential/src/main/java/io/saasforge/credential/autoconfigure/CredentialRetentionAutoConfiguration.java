package io.saasforge.credential.autoconfigure;

import io.saasforge.credential.adapter.maintenance.CredentialSecretRetentionContributor;
import io.saasforge.credential.adapter.maintenance.CredentialSecretRetentionContributor.Target;
import io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService;
import io.saasforge.credential.core.service.CredentialSecretRetentionService;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialRetentionScanPort;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthAttemptRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = {CredentialRuntimeAutoConfiguration.class, CredentialOAuthAuthorizationAutoConfiguration.class})
@ConditionalOnBean({CredentialRepository.class, OAuthAttemptRepository.class, OAuthTokenService.class,
        CredentialEnvelopeMaintenanceService.class, CredentialRetentionScanPort.class})
public class CredentialRetentionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(CredentialSecretRetentionService.class)
    public CredentialSecretRetentionService credentialSecretRetentionService(CredentialRepository records,
            OAuthAttemptRepository attempts, OAuthTokenService tokens, CredentialEnvelopeMaintenanceService envelopes,
            CredentialUnitOfWork transactions, ObjectProvider<Clock> clocks) {
        return new CredentialSecretRetentionService(records, attempts, tokens, envelopes, transactions,
                clocks.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(name = "credentialSecretRetentionContributor")
    public CredentialSecretRetentionContributor credentialSecretRetentionContributor(
            CredentialRetentionScanPort scan, CredentialSecretRetentionService service) {
        return new CredentialSecretRetentionContributor(Target.TENANT, scan, service::purge);
    }
}
