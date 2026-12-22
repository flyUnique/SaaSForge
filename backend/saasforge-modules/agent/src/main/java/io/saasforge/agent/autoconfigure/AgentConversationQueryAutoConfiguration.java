package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.thread.AgentConversationQueryService;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentConversationRunReader;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = AgentRuntimeQueryAutoConfiguration.class)
@ConditionalOnBean({AgentThreadService.class, AgentConversationRunReader.class,
        AgentRunStepRepository.class, AgentApprovalRepository.class})
public class AgentConversationQueryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AgentConversationQueryService agentConversationQueryService(
            AgentThreadService threads, AgentConversationRunReader runs, AgentRunStepRepository steps,
            AgentApprovalRepository approvals) {
        return new AgentConversationQueryService(threads, runs, steps, approvals);
    }
}
