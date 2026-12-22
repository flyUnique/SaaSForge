package io.saasforge.agent.application.capability;

import io.saasforge.agent.autoconfigure.AgentCapabilityInstallationAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentCapabilityInstallationConfigurationTest {
    @Test void missingResourceAuthorityBacksOffRatherThanReportingReady() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentCapabilityInstallationAutoConfiguration.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))

                .withBean(NativeInstallationJournal.class, () -> mock(NativeInstallationJournal.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, () -> mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class))
                .withBean(Clock.class, Clock::systemUTC)
                ;
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentCapabilityInstallationService.class));
        runner.withBean(AgentCapabilityDeploymentPort.class, () -> mock(AgentCapabilityDeploymentPort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentCapabilityInstallationService.class));
    }
}
