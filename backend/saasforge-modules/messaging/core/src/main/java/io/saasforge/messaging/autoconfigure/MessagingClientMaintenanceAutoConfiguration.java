package io.saasforge.messaging.autoconfigure;

import io.saasforge.messaging.adapter.runtime.MessagingClientRegistry;
import io.saasforge.messaging.core.MessagingProbeRegistry;
import io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService;
import io.saasforge.scheduledtask.adapter.scheduler.spring.SpringNodeFixedDelayTask;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.TaskScheduler;

@AutoConfiguration(after = {MessagingRuntimeAutoConfiguration.class, MessagingConfigurationAutoConfiguration.class}, afterName = {
        "org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration",
        "io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration"})
@EnableConfigurationProperties(MessagingClientProperties.class)
public class MessagingClientMaintenanceAutoConfiguration {
    private static final int MAX_OWNED_PROBES = 8;

    @Bean
    @ConditionalOnBean(MessagingClientRegistry.class)
    public SpringNodeFixedDelayTask messagingClientMaintenance(MessagingClientRegistry clients, TaskScheduler scheduler, MessagingClientProperties properties) {
        return new SpringNodeFixedDelayTask(scheduler, clients::evictIdle, properties.getReconcileInterval());
    }

    @Bean
    @ConditionalOnBean({MessagingConfigurationInspectionService.class, TaskScheduler.class})
    public MessagingProbeRegistry messagingProbeRegistry() {
        return new MessagingProbeRegistry(MAX_OWNED_PROBES);
    }

    @Bean
    @ConditionalOnBean({MessagingConfigurationInspectionService.class, TaskScheduler.class})
    public SpringNodeFixedDelayTask messagingProbeMaintenance(MessagingProbeRegistry probes, TaskScheduler scheduler, MessagingClientProperties properties) {
        return new SpringNodeFixedDelayTask(scheduler, probes::retryPending, properties.getReconcileInterval());
    }
}
