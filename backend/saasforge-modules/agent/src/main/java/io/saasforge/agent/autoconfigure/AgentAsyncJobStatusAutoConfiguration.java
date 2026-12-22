package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.asynctask.AsyncTaskAgentAsyncJobStatusAdapter;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        after = AsyncTaskRuntimeAutoConfiguration.class,
        before = AgentScopeAutoConfiguration.class)
@ConditionalOnBean(AsyncJobRepository.class)
public class AgentAsyncJobStatusAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AgentAsyncJobStatusPort agentAsyncJobStatusPort(AsyncJobRepository jobs) {
        return new AsyncTaskAgentAsyncJobStatusAdapter(jobs);
    }
}
