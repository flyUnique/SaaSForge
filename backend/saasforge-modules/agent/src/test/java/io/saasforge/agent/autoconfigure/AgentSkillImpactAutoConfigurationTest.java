package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillImpactMapper;
import io.saasforge.agent.application.skill.AgentSkillImpactService;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentSkillImpactAutoConfigurationTest {
    @Test
    void registersBothProjectionsWhenSkillPersistenceIsPresent() {
        var context = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentSkillImpactAutoConfiguration.class));
        context.run(result -> assertThat(result).hasNotFailed().doesNotHaveBean(AgentSkillImpactService.class));
        context.withBean(AgentSkillReleaseRepository.class, () -> mock(AgentSkillReleaseRepository.class))
                .withBean(AgentSkillImpactMapper.class, () -> mock(AgentSkillImpactMapper.class))
                .run(result -> assertThat(result).hasNotFailed()
                        .hasSingleBean(AgentSkillImpactRepository.class)
                        .hasSingleBean(AgentSkillImpactService.class));
    }
}
