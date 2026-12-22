package io.saasforge.messaging.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.messaging.adapter.event.DomainEventMessageHandler;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.messaging.port.MessagePublisher;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MessagingEventBridgeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessagingEventBridgeAutoConfiguration.class));

    @Test
    void registersOutboxPublisherWhenMessagingPublisherAndObjectMapperExist() {
        contextRunner
                .withPropertyValues("saasforge.messaging.enabled=true")
                .withBean(MessagePublisher.class, () -> org.mockito.Mockito.mock(MessagePublisher.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> assertThat(context).hasSingleBean(OutboxEventPublisher.class));
    }

    @Test
    void registersDomainEventHandlerWithOrWithoutListeners() {
        contextRunner
                .withPropertyValues("saasforge.messaging.enabled=true")
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> assertThat(context).hasSingleBean(DomainEventMessageHandler.class));

        contextRunner
                .withPropertyValues("saasforge.messaging.enabled=true")
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(DomainEventListener.class, SampleListener::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(DomainEventMessageHandler.class);
                    assertThat(context).getBeans(MessageHandler.class).hasSize(1);
                });
    }

    @Test
    void masterSwitchPreventsEventBridgeBeans() {
        contextRunner
                .withBean(MessagePublisher.class, () -> org.mockito.Mockito.mock(MessagePublisher.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(OutboxEventPublisher.class);
                    assertThat(context).doesNotHaveBean(DomainEventMessageHandler.class);
                });
    }

    private static final class SampleListener implements DomainEventListener {
        @Override
        public String listenerName() {
            return "sample";
        }

        @Override
        public String eventType() {
            return "Sample";
        }

        @Override
        public EventDispatchMode dispatchMode() {
            return EventDispatchMode.MQ_ASYNC;
        }

        @Override
        public void onEvent(EventEnvelope envelope) {
        }
    }
}
