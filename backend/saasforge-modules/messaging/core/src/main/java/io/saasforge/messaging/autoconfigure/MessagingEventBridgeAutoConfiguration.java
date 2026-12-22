package io.saasforge.messaging.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.messaging.adapter.event.DomainEventMessageHandler;
import io.saasforge.messaging.adapter.event.MessagingOutboxEventPublisher;
import io.saasforge.messaging.port.MessagePublisher;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

import java.util.List;

@AutoConfiguration(
        after = {MessagingRuntimeAutoConfiguration.class, JacksonAutoConfiguration.class},
        beforeName = "io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration"
)
@ConditionalOnProperty(prefix = "saasforge.messaging", name = "enabled", havingValue = "true")
public class MessagingEventBridgeAutoConfiguration {

    @Bean
    @ConditionalOnBean({MessagePublisher.class, ObjectMapper.class})
    @ConditionalOnMissingBean(OutboxEventPublisher.class)
    public OutboxEventPublisher messagingOutboxEventPublisher(
            MessagePublisher messagePublisher,
            ObjectMapper objectMapper,
            ObjectProvider<EventCatalog> eventCatalog
    ) {
        return new MessagingOutboxEventPublisher(messagePublisher, objectMapper, eventCatalog::getIfAvailable);
    }

    @Bean
    @ConditionalOnBean(ObjectMapper.class)
    @ConditionalOnMissingBean(DomainEventMessageHandler.class)
    public DomainEventMessageHandler domainEventMessageHandler(
            List<DomainEventListener> listeners,
            ObjectMapper objectMapper
    ) {
        return new DomainEventMessageHandler(listeners, objectMapper);
    }
}
