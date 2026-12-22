package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.asynctask.AsyncTaskAgentRunDispatchAdapter;
import io.saasforge.agent.port.execution.AgentRunDispatchPort;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Produces the dispatch bridge before application services evaluate their external port dependency. */
@AutoConfiguration(after = AsyncTaskRuntimeAutoConfiguration.class, before = AgentApplicationAutoConfiguration.class)
@ConditionalOnBean(AsyncJobService.class)
public class AgentRunDispatchAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AgentRunDispatchPort asyncTaskAgentRunDispatchPort(AsyncJobService jobs) {
        return new AsyncTaskAgentRunDispatchAdapter(jobs, 3, 0);
    }
}
