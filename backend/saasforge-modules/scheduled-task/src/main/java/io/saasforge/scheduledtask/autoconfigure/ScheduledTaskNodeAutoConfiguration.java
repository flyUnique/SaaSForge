package io.saasforge.scheduledtask.autoconfigure;

import io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import java.net.InetAddress;
import java.net.UnknownHostException;

@AutoConfiguration(before = {ScheduledTaskSpringSchedulerAutoConfiguration.class, ScheduledTaskXxlJobAutoConfiguration.class})
public class ScheduledTaskNodeAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ScheduledTaskNodeIdentity.class)
    public ScheduledTaskNodeIdentity scheduledTaskNodeIdentity(Environment environment) {
        String configured = environment.getProperty("saasforge.scheduled-task.node-id");
        if (configured != null && !configured.isBlank()) return ScheduledTaskNodeIdentity.of(configured);
        String envNodeId = System.getenv("SCHEDULED_TASK_NODE_ID");
        if (envNodeId != null && !envNodeId.isBlank()) return ScheduledTaskNodeIdentity.of(envNodeId);
        try {
            return ScheduledTaskNodeIdentity.of(InetAddress.getLocalHost().getHostName());
        } catch (UnknownHostException exception) {
            throw new IllegalStateException("configure saasforge.scheduled-task.node-id when the host identity is unavailable", exception);
        }
    }
}
