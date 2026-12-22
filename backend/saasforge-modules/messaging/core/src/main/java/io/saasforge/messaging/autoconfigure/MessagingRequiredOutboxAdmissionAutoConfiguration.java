package io.saasforge.messaging.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.messaging.adapter.event.MessagingOutboxEventPublisher;
import io.saasforge.messaging.core.DefaultMessagePublisher;
import io.saasforge.messaging.port.MessageOutboxRepository;
import io.saasforge.messaging.port.MessagePublishFailureHandler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.List;

/** Required local database admission stays available while broker dispatch is stopped. */
@AutoConfiguration(after = {MessagingPersistenceAutoConfiguration.class, MessagingRuntimeAutoConfiguration.class,
        MessagingEventBridgeAutoConfiguration.class, MessagingConfigurationAutoConfiguration.class, JacksonAutoConfiguration.class},
        beforeName = "io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration")
@ConditionalOnProperty(prefix = "saasforge.messaging", name = "enabled", havingValue = "false", matchIfMissing = true)
@ConditionalOnBean({MessageOutboxRepository.class, ObjectMapper.class})
@EnableConfigurationProperties(MessagingProperties.class)
public class MessagingRequiredOutboxAdmissionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(OutboxEventPublisher.class)
    public OutboxEventPublisher requiredOutboxAdmission(MessagingProperties properties, MessageOutboxRepository repository,
            ObjectMapper json, ObjectProvider<EventCatalog> catalog, ObjectProvider<Clock> clocks,
            io.saasforge.messaging.core.MessagingTargetResolver targets,
            ObjectProvider<org.springframework.transaction.PlatformTransactionManager> transactionManagers) {
        var messages = new DefaultMessagePublisher(targets, (target,envelope) -> { throw new UnsupportedOperationException("Broker dispatch is disabled"); }, repository,
                () -> MybatisPlusIdGenerator.nextId().toString(), clocks.getIfAvailable(Clock::systemUTC),
                MessagePublishFailureHandler.noOp(), properties.outbox().maxAttempts(),
                MessagingRuntimeAutoConfiguration.committedOutboxTransaction(transactionManagers), () -> null, io.saasforge.messaging.core.MessageMetrics.noop());
        var required = new MessagingOutboxEventPublisher(messages, json, catalog::getIfAvailable);
        return new OutboxEventPublisher() {
            @Override public void enqueue(String listenerName, EventEnvelope envelope) {
                throw new UnsupportedOperationException("ordinary MQ event delivery is disabled");
            }
            @Override public void enqueueRequired(String listenerName, EventEnvelope envelope) {
                required.enqueueRequired(listenerName, envelope);
            }
        };
    }
}
