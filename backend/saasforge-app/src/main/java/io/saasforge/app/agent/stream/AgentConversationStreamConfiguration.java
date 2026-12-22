package io.saasforge.app.agent.stream;

import io.saasforge.agent.application.thread.AgentConversationQueryService;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.app.agent.config.AgentSecurityBridgeConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;

@AutoConfiguration(
        after = AgentSecurityBridgeConfiguration.class,
        afterName = {
                "io.saasforge.agent.autoconfigure.AgentConversationQueryAutoConfiguration",
                "io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration"
        })
@ConditionalOnBean({
        AgentConversationQueryService.class,
        AgentCurrentSecurityContextResolver.class,
        TaskScheduler.class,
        Clock.class
})
public class AgentConversationStreamConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentConversationStreamService agentConversationStreamService(
            AgentConversationQueryService query,
            AgentCurrentSecurityContextResolver currentSecurityContextResolver,
            TaskScheduler scheduler,
            Clock clock) {
        return new AgentConversationStreamService(
                query, new AgentEventViewerSecurityContextResolver(currentSecurityContextResolver), scheduler, clock);
    }
}
