package io.saasforge.sandbox.application.config;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.sandbox.autoconfigure.SandboxConfigurationInstallationAutoConfiguration;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SandboxConfigurationInstallationConfigurationTest {
    @Test void requiresFreshAuthorizationAndAssemblesWithAllOwningPorts() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(SandboxConfigurationInstallationAutoConfiguration.class))
                .withBean(SandboxConfigurationRepository.class, () -> mock(SandboxConfigurationRepository.class))
                .withBean(SandboxConfigurationService.class, () -> mock(SandboxConfigurationService.class))
                .withBean(NativeInstallationJournal.class, () -> mock(NativeInstallationJournal.class));
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SandboxConfigurationInstallationService.class));
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(SandboxConfigurationInstallationService.class));
    }
}
