package io.saasforge.messaging.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.messaging.adapter.runtime.MessagingSubscriptionCoordinator;
import io.saasforge.messaging.core.MessageConsumerDispatcher;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.config.MessagingConnectionAccessResolver;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import io.saasforge.messaging.port.config.MessagingSubscriptionObservationRepository;
import io.saasforge.scheduledtask.adapter.scheduler.spring.SpringNodeFixedDelayTask;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.TaskScheduler;
import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = MessagingRuntimeAutoConfiguration.class)
@ConditionalOnProperty(prefix = "saasforge.messaging", name = {"enabled", "consumer.enabled"}, havingValue = "true")
@EnableConfigurationProperties(MessagingClientProperties.class)
public class MessagingSubscriptionAutoConfiguration {
    @Bean(name="messagingLifecycleExecutor",destroyMethod="shutdownNow")
    @ConditionalOnMissingBean(name="messagingLifecycleExecutor")
    public java.util.concurrent.ExecutorService messagingLifecycleExecutor(ApplicationContext context) {
        var applicationLoader=java.util.Objects.requireNonNull(context.getClassLoader(),"messaging application ClassLoader");
        var isolatedThreads=Thread.ofVirtual().name("saasforge-messaging-lifecycle-",0).inheritInheritableThreadLocals(false).factory();
        return java.util.concurrent.Executors.newThreadPerTaskExecutor(task -> {
            var thread=isolatedThreads.newThread(task);
            // Restore only the trusted application loader after disabling all inherited thread locals.
            thread.setContextClassLoader(applicationLoader);
            return thread;
        });
    }
    @Bean
    @ConditionalOnMissingBean(MessagingSubscriptionCoordinator.class)
    public MessagingSubscriptionCoordinator messagingSubscriptionCoordinator(MessagingSubscriptionCatalog catalog,
            MessagingConnectionAccessResolver access, List<BrokerClientFactory> factories, MessageConsumerDispatcher dispatcher,
            MessagingSubscriptionObservationRepository observations, MessagingNodeIdentity node, Clock clock, MessagingClientProperties properties,
            @org.springframework.beans.factory.annotation.Qualifier("messagingLifecycleExecutor") java.util.concurrent.Executor lifecycle) {
        return new MessagingSubscriptionCoordinator(catalog, access, factories, dispatcher, observations, node, clock,
                properties.getSubscriptionBatchSize(), properties.getMaxConsumers(), properties.getStopTimeout(), MybatisPlusIdGenerator::nextId,lifecycle);
    }
    @Bean
    public SpringNodeFixedDelayTask messagingSubscriptionMaintenance(MessagingSubscriptionCoordinator coordinator,
            TaskScheduler scheduler, MessagingClientProperties properties) {
        return new SpringNodeFixedDelayTask(scheduler, coordinator::reconcile, properties.getReconcileInterval());
    }
}
