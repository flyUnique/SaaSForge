package io.saasforge.messaging.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.messaging.adapter.runtime.SpringMessageConsumerRegistrar;
import io.saasforge.messaging.adapter.runtime.SpringMessageOutboxWakeup;
import io.saasforge.messaging.core.DefaultMessagePublisher;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageConsumerDispatcher;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.MessageMetrics;
import io.saasforge.messaging.core.MessageOutboxDispatcher;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MicrometerMessageMetrics;
import io.saasforge.messaging.port.BrokerMessageSender;
import io.saasforge.messaging.port.BrokerConsumerRegistrar;
import io.saasforge.messaging.port.BrokerConsumerSwitch;
import io.saasforge.messaging.port.MessageConsumeLogRepository;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.messaging.port.MessageIdGenerator;
import io.saasforge.messaging.port.MessageOutboxRepository;
import io.saasforge.messaging.port.MessageOutboxWakeup;
import io.saasforge.messaging.port.MessagePublishFailureHandler;
import io.saasforge.messaging.port.MessagePublisher;
import io.saasforge.messaging.port.MessageTargetSender;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.scheduledtask.adapter.scheduler.spring.SpringNodeFixedDelayTask;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@AutoConfiguration(after = {MessagingPersistenceAutoConfiguration.class, MessagingConfigurationAutoConfiguration.class})
@ConditionalOnProperty(prefix = "saasforge.messaging", name = "enabled", havingValue = "true")
@EnableConfigurationProperties({MessagingProperties.class,MessagingClientProperties.class})
public class MessagingRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock messagingRuntimeClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(MessageTargetSender.class)
    public io.saasforge.messaging.adapter.runtime.MessagingClientRegistry messageTargetSender(
            List<io.saasforge.messaging.port.BrokerClientFactory> factories,
            io.saasforge.messaging.port.config.MessagingConnectionAccessResolver access,
            Clock clock,MessagingClientProperties properties) {
        return new io.saasforge.messaging.adapter.runtime.MessagingClientRegistry(factories,access,clock,properties.getMaxProducers(),properties.getIdleTimeout());
    }

    @Bean
    @ConditionalOnMissingBean(MessageIdGenerator.class)
    public MessageIdGenerator messageIdGenerator() {
        return () -> MybatisPlusIdGenerator.nextId().toString();
    }

    @Bean
    @ConditionalOnMissingBean(MessagePublishFailureHandler.class)
    public MessagePublishFailureHandler messagePublishFailureHandler() {
        return MessagePublishFailureHandler.noOp();
    }

    @Bean
    @ConditionalOnBean(MeterRegistry.class)
    @ConditionalOnMissingBean(MessageMetrics.class)
    public MessageMetrics messageMetrics(MeterRegistry meterRegistry) {
        return new MicrometerMessageMetrics(meterRegistry);
    }

    @Bean
    @ConditionalOnMissingBean(MessagePublisher.class)
    @ConditionalOnBean(MessageOutboxRepository.class)
    public MessagePublisher messagePublisher(
            MessagingProperties properties,
            MessagingTargetResolver targets,
            MessageTargetSender sender,
            MessageOutboxRepository outboxRepository,
            MessageIdGenerator messageIdGenerator,
            Clock clock,
            MessagePublishFailureHandler failureHandler,
            ObjectProvider<PlatformTransactionManager> transactionManagers,
            ObjectProvider<MessageOutboxWakeup> outboxWakeups,
            ObjectProvider<MessageMetrics> metrics
    ) {
        return new DefaultMessagePublisher(
                targets, sender, outboxRepository, messageIdGenerator, clock, failureHandler,
                properties.outbox().maxAttempts(), committedOutboxTransaction(transactionManagers),
                () -> outboxWakeups.getIfAvailable(),
                metrics.getIfAvailable(MessageMetrics::noop),
                brokerNetworkBoundary(transactionManagers)
        );
    }

    @Bean
    @ConditionalOnMissingBean(MessageOutboxDispatcher.class)
    @ConditionalOnBean(MessageOutboxRepository.class)
    public MessageOutboxDispatcher messageOutboxDispatcher(
            MessagingProperties properties,
            MessageOutboxRepository outboxRepository,
            MessagingTargetResolver targets,
            MessageTargetSender sender,
            ObjectProvider<MessageMetrics> metrics
    ) {
        return new MessageOutboxDispatcher(
                outboxRepository,
                targets,
                sender,
                properties.outbox().retryDelay(),
                properties.outbox().sendingLease(),
                metrics.getIfAvailable(MessageMetrics::noop)
        );
    }

    @Bean
    @ConditionalOnMissingBean(MessageOutboxWakeup.class)
    @ConditionalOnProperty(prefix = "saasforge.messaging.outbox", name = "enabled", havingValue = "true")
    @ConditionalOnBean({MessageOutboxRepository.class, TaskScheduler.class})
    public MessageOutboxWakeup messageOutboxWakeup(
            MessageOutboxDispatcher dispatcher,
            TaskScheduler taskScheduler,
            Clock clock
    ) {
        return new SpringMessageOutboxWakeup(dispatcher, taskScheduler, clock);
    }

    @Bean
    @ConditionalOnMissingBean(MessageConsumerDispatcher.class)
    @ConditionalOnBean(MessageConsumeLogRepository.class)
    public MessageConsumerDispatcher messageConsumerDispatcher(
            MessagingProperties properties,
            MessageConsumeLogRepository consumeLogRepository,
            MessagingTargetResolver targets,
            ObjectProvider<MessageHandler> handlers,
            Clock clock,
            ObjectProvider<MessageMetrics> metrics
    ) {
        return new MessageConsumerDispatcher(
                consumeLogRepository,
                targets,
                () -> handlers.orderedStream().toList(),
                clock,
                consumerCode -> properties.consumer().enabled(),
                metrics.getIfAvailable(MessageMetrics::noop)
        );
    }

    @Bean
    @ConditionalOnMissingBean(name = "messageOutboxScheduler")
    @ConditionalOnProperty(prefix = "saasforge.messaging.outbox", name = "enabled", havingValue = "true")
    public SpringNodeFixedDelayTask messageOutboxScheduler(
            MessagingProperties properties,
            MessageOutboxDispatcher dispatcher,
            TaskScheduler taskScheduler,
            Clock clock
    ) {
        var outbox = properties.outbox();
        int batchSize = outbox.batchSize();
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be positive");
        }
        return new SpringNodeFixedDelayTask(taskScheduler,
                () -> dispatcher.dispatchBatch(clock.instant(), batchSize), outbox.scanInterval());
    }

    private static java.util.function.Consumer<Runnable> brokerNetworkBoundary(
            ObjectProvider<PlatformTransactionManager> transactionManagers) {
        var transactions = new TransactionTemplate(transactionManagers.getObject());
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        return work -> transactions.executeWithoutResult(ignored -> work.run());
    }

    public static TransactionOperations committedOutboxTransaction(
            ObjectProvider<PlatformTransactionManager> transactionManagers
    ) {
        PlatformTransactionManager transactionManager = transactionManagers.getIfUnique();
        if (transactionManager == null) {
            throw new IllegalStateException("messaging requires one transaction manager for durable admission");
        }
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return transactionTemplate;
    }
}
