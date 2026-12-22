package io.saasforge.agent.application.definition;

import io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration;
import io.saasforge.agent.core.definition.AgentReleaseValidator;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentReleaseInstallationConfigurationTest {
    @Test void missingResourceAuthorityBacksOffRatherThanReportingReady() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentReleaseInstallationAutoConfiguration.class))
                .withBean(AgentDefinitionRepository.class, () -> mock(AgentDefinitionRepository.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean(AgentSkillReleaseRepository.class, () -> mock(AgentSkillReleaseRepository.class))
                .withBean(AgentReleaseValidator.class, () -> mock(AgentReleaseValidator.class))
                .withBean(AgentModelProfileCompatibilityPort.class, () -> mock(AgentModelProfileCompatibilityPort.class))

                .withBean(io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.class, () -> mock(io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.class))
                .withBean(NativeInstallationJournal.class, () -> mock(NativeInstallationJournal.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, () -> mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class))
                .withBean(Clock.class, Clock::systemUTC)
                ;
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentReleaseInstallationService.class));
        runner.withBean(AgentReleaseResourcePort.class, () -> mock(AgentReleaseResourcePort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentReleaseInstallationService.class));
    }
}
