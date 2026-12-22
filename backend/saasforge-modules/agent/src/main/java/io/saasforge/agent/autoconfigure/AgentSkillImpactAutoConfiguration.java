package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillImpactMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentSkillImpactRepository;
import io.saasforge.agent.application.skill.AgentSkillImpactService;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.security.AuthorizationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;

@AutoConfiguration(after = AgentPersistenceAutoConfiguration.class, before = AgentSkillAutoConfiguration.class)
@ConditionalOnBean(AgentSkillReleaseRepository.class)
public class AgentSkillImpactAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AgentSkillImpactRepository agentSkillImpactRepository(AgentSkillImpactMapper mapper) {
        return new MybatisAgentSkillImpactRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentSkillImpactService agentSkillImpactService(AgentSkillImpactRepository repository,
            @Lazy AuthorizationPort authorization) {
        return new AgentSkillImpactService(repository, authorization);
    }
}
