package io.saasforge.app.agent.stream;

import io.saasforge.agent.application.event.AgentRunEventQueryService;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.app.agent.config.AgentSecurityBridgeConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;

@AutoConfiguration(
        after = AgentSecurityBridgeConfiguration.class,
        afterName = {
                "io.saasforge.agent.autoconfigure.AgentRuntimeQueryAutoConfiguration",
                "io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration"
        }
)
@ConditionalOnBean({
        AgentRunEventQueryService.class,
        AgentCurrentSecurityContextResolver.class,
        TaskScheduler.class,
        Clock.class
})
@EnableConfigurationProperties(AgentRunEventStreamProperties.class)
public class AgentRunEventStreamConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentEventViewerSecurityContextResolver agentEventViewerSecurityContextResolver(
            AgentCurrentSecurityContextResolver currentSecurityContextResolver
    ) {
        return new AgentEventViewerSecurityContextResolver(currentSecurityContextResolver);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunEventStreamService agentRunEventStreamService(
            AgentRunEventQueryService queryService,
            AgentEventViewerSecurityContextResolver securityContextResolver,
            TaskScheduler taskScheduler,
            AgentRunEventStreamProperties properties,
            Clock clock
    ) {
        return new AgentRunEventStreamService(queryService, securityContextResolver, taskScheduler, properties, clock);
    }
}
