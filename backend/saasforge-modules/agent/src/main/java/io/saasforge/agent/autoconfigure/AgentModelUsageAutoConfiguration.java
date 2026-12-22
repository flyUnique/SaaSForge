package io.saasforge.agent.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.persistence.runtime.AgentModelUsageReconciliation;
import io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(after = AgentRuntimeAutoConfiguration.class)
@ConditionalOnBean({JdbcTemplate.class, AgentRuntimeGovernancePort.class})
public class AgentModelUsageAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AgentModelUsageReconciliation agentModelUsageReconciliation(
            JdbcTemplate jdbc, ObjectMapper json, AgentRuntimeGovernancePort governance) {
        return new AgentModelUsageReconciliation(jdbc, json, governance);
    }
}
