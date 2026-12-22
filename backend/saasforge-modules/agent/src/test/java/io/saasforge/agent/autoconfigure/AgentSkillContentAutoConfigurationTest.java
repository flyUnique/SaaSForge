package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.skill.AgentSkillContentQueryService;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentSkillContentAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentSkillContentAutoConfiguration.class))
            .withBean(AgentSkillDefinitionRepository.class, () -> mock(AgentSkillDefinitionRepository.class))
            .withBean(AgentSkillReleaseRepository.class, () -> mock(AgentSkillReleaseRepository.class));

    @Test
    void assemblesExplicitContentPreviewWithoutAuditDependencies() {
        runner
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentSkillContentQueryService.class));
    }
}
