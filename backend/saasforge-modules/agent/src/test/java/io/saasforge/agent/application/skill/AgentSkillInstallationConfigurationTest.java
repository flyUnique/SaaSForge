package io.saasforge.agent.application.skill;

import io.saasforge.agent.autoconfigure.AgentSkillInstallationAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillResourcePort;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentSkillInstallationConfigurationTest {
    @Test void missingResourceAuthorityBacksOffRatherThanReportingReady() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentSkillInstallationAutoConfiguration.class))
                .withBean(AgentSkillDefinitionRepository.class, () -> mock(AgentSkillDefinitionRepository.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean(AgentSkillReleaseRepository.class, () -> mock(AgentSkillReleaseRepository.class))

                .withBean(NativeInstallationJournal.class, () -> mock(NativeInstallationJournal.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, () -> mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class))
                .withBean(Clock.class, Clock::systemUTC)
                ;
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentSkillInstallationService.class));
        runner.withBean(AgentSkillResourcePort.class, () -> mock(AgentSkillResourcePort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentSkillInstallationService.class));
    }
}
