package io.saasforge.sandbox.autoconfigure;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {SandboxRuntimeAutoConfiguration.class, SandboxPersistenceAutoConfiguration.class},
        afterName = {"io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration",
                "io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration"})
@ConditionalOnBean({SandboxConfigurationRepository.class, SandboxConfigurationService.class,
        MetadataOwnerAuthorizationPort.class, NativeInstallationJournal.class})
public class SandboxConfigurationInstallationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(SandboxConfigurationInstallationService.class)
    SandboxConfigurationInstallationService sandboxConfigurationInstallationService(SandboxConfigurationRepository repository,
            SandboxConfigurationService configurations, MetadataOwnerAuthorizationPort authority, NativeInstallationJournal journal) {
        return new SandboxConfigurationInstallationService(repository, configurations, authority, journal);
    }
}
