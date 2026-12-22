package io.saasforge.app.messaging;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.port.AsyncJobMessagePublisher;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.messaging.adapter.event.DomainEventMessageHandler;
import io.saasforge.messaging.asynctask.AsyncJobMessageHandler;
import io.saasforge.messaging.autoconfigure.MessagingProperties;
import io.saasforge.messaging.core.MessageConsumerDispatcher;
import io.saasforge.messaging.core.MessageOutboxDispatcher;
import io.saasforge.messaging.kafka.KafkaBrokerClientFactory;
import io.saasforge.messaging.kafka.KafkaBrokerMessageSender;
import io.saasforge.messaging.port.MessagePublisher;
import io.saasforge.messaging.rabbitmq.RabbitBrokerClientFactory;
import io.saasforge.messaging.rabbitmq.RabbitBrokerMessageSender;
import io.saasforge.messaging.rocketmq.RocketMqBrokerClientFactory;
import io.saasforge.messaging.rocketmq.RocketMqBrokerMessageSender;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "saasforge.messaging.enabled=true"
)
class MessagingEnabledApplicationContextTest extends MessagingApplicationContextTestSupport {

    @Autowired
    private ApplicationContext context;

    @Test
    void enabledMessagingWiresRuntimeBridgesAndBrokerAdapters() {
        assertThat(context.getBean(MessagingProperties.class).enabled()).isTrue();
        assertThat(context.getBeansOfType(MessagePublisher.class)).hasSize(1);
        assertThat(context.getBeansOfType(MessageOutboxDispatcher.class)).hasSize(1);
        assertThat(context.getBeansOfType(MessageConsumerDispatcher.class)).hasSize(1);
        assertThat(context.getBeansOfType(OutboxEventPublisher.class)).hasSize(1);
        assertThat(context.getBeansOfType(DomainEventMessageHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(AsyncJobMessagePublisher.class)).hasSize(1);
        assertThat(context.getBeansOfType(AsyncJobMessageHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(KafkaBrokerMessageSender.class)).isEmpty();
        assertThat(context.getBeansOfType(RabbitBrokerMessageSender.class)).isEmpty();
        assertThat(context.getBeansOfType(RocketMqBrokerMessageSender.class)).isEmpty();
        assertThat(context.getBeansOfType(KafkaBrokerClientFactory.class)).hasSize(1);
        assertThat(context.getBeansOfType(RabbitBrokerClientFactory.class)).hasSize(1);
        assertThat(context.getBeansOfType(RocketMqBrokerClientFactory.class)).hasSize(1);
    }

}
