package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.skill.AgentSkillContentQueryService;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentSkillAutoConfiguration.class, AgentRuntimeQueryAutoConfiguration.class})
@ConditionalOnBean({AgentSkillDefinitionRepository.class, AgentSkillReleaseRepository.class})
public class AgentSkillContentAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AgentSkillContentQueryService agentSkillContentQueryService(AgentSkillDefinitionRepository definitions,
            AgentSkillReleaseRepository releases) {
        return new AgentSkillContentQueryService(definitions, releases);
    }
}
