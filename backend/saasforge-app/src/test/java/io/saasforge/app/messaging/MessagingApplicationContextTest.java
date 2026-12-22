package io.saasforge.app.messaging;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.port.AsyncJobMessagePublisher;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.messaging.adapter.event.DomainEventMessageHandler;
import io.saasforge.messaging.autoconfigure.MessagingProperties;
import io.saasforge.messaging.core.MessageConsumerDispatcher;
import io.saasforge.messaging.core.MessageOutboxDispatcher;
import io.saasforge.messaging.kafka.KafkaBrokerMessageSender;
import io.saasforge.messaging.rabbitmq.RabbitBrokerMessageSender;
import io.saasforge.messaging.rocketmq.RocketMqBrokerMessageSender;
import io.saasforge.messaging.port.MessagePublisher;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.amqp.health.RabbitHealthIndicator;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.kafka.core.KafkaTemplate;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
class MessagingApplicationContextTest extends MessagingApplicationContextTestSupport {

    @Autowired
    private ApplicationContext context;

    @Test
    void applicationStartsWithMessagingDisabledByDefault() {
        MessagingProperties messagingProperties = context.getBean(MessagingProperties.class);

        assertThat(context.getBeansOfType(MessagingProperties.class)).hasSize(1);
        assertThat(messagingProperties.enabled()).isFalse();
        assertThat(context.getBeansOfType(MessagePublisher.class)).isEmpty();
        assertThat(context.getBeansOfType(MessageOutboxDispatcher.class)).isEmpty();
        assertThat(context.getBeansOfType(MessageConsumerDispatcher.class)).isEmpty();
        assertThat(context.getBeansOfType(OutboxEventPublisher.class)).hasSize(1);
        OutboxEventPublisher requiredAdmission = context.getBean(OutboxEventPublisher.class);
        EventEnvelope event = new EventEnvelope("event-disabled-broker", "test.ready", 1,
                "test", "3", Instant.EPOCH, Map.of("requestId", "3"),
                Map.of("executionScope", "APP", "tenantId", "2", "sourceAppId", "10", "traceId", "trace-disabled-broker"));
        assertThatThrownBy(() -> requiredAdmission.enqueue("listener", event))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> requiredAdmission.enqueueRequired("listener", event))
                .hasMessageContaining("requires a transaction");
        assertThat(context.getBeansOfType(DomainEventMessageHandler.class)).isEmpty();
        assertThat(context.getBeansOfType(AsyncJobMessagePublisher.class)).isEmpty();
        assertThat(context.getBeansOfType(KafkaBrokerMessageSender.class)).isEmpty();
        assertThat(context.getBeansOfType(RabbitBrokerMessageSender.class)).isEmpty();
        assertThat(context.getBeansOfType(RocketMqBrokerMessageSender.class)).isEmpty();
        assertThat(context.getBeansOfType(ConnectionFactory.class)).isEmpty();
        assertThat(context.getBeansOfType(RabbitTemplate.class)).isEmpty();
        assertThat(context.getBeansOfType(RabbitHealthIndicator.class)).isEmpty();
        assertThat(context.getBeansOfType(KafkaTemplate.class)).isEmpty();
        assertThat(context.getBeansOfType(DefaultMQProducer.class)).isEmpty();
    }

    @Test
    void applicationYamlDefinesDeploymentRolesWithoutStaticBrokerRoutes() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> source = loader.load(
                "application",
                new FileSystemResource("src/main/resources/application.yml")
        ).getFirst();

        assertThat(source.getProperty("saasforge.messaging.enabled"))
                .isEqualTo("${MESSAGING_ENABLED:false}");
        assertThat(source.getProperty("saasforge.messaging.default-publish-mode"))
                .isNull();
        assertThat(source.getProperty("saasforge.messaging.outbox.enabled"))
                .isEqualTo("${MESSAGING_OUTBOX_ENABLED:false}");
        assertThat(source.getProperty("saasforge.messaging.consumer.enabled"))
                .isEqualTo("${MESSAGING_CONSUMER_ENABLED:false}");
        assertThat(source.getProperty("saasforge.messaging.channels.domain-event.broker"))
                .isNull();
        assertThat(source.getProperty("saasforge.messaging.channels.async-job.broker"))
                .isNull();
    }
}
