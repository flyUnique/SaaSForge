package io.saasforge.credential.autoconfigure;

import io.saasforge.credential.adapter.maintenance.CredentialSecretRetentionContributor;
import io.saasforge.credential.adapter.maintenance.CredentialSecretRetentionContributor.Target;
import io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService;
import io.saasforge.credential.port.CredentialRetentionScanPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = CredentialRuntimeAutoConfiguration.class)
@ConditionalOnBean({CredentialEnvelopeMaintenanceService.class, CredentialRetentionScanPort.class})
public class CredentialSharedRetentionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(name = "credentialAppSecretRetentionContributor")
    public CredentialSecretRetentionContributor credentialAppSecretRetentionContributor(
            CredentialRetentionScanPort scan, CredentialEnvelopeMaintenanceService envelopes) {
        return new CredentialSecretRetentionContributor(Target.APP, scan, envelopes::destroyLongTerm);
    }

    @Bean
    @ConditionalOnMissingBean(name = "credentialPlatformSecretRetentionContributor")
    public CredentialSecretRetentionContributor credentialPlatformSecretRetentionContributor(
            CredentialRetentionScanPort scan, CredentialEnvelopeMaintenanceService envelopes) {
        return new CredentialSecretRetentionContributor(Target.GLOBAL, scan, envelopes::destroyLongTerm);
    }
}
