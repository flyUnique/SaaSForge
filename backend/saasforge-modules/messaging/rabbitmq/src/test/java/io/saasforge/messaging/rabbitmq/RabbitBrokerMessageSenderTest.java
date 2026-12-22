package io.saasforge.messaging.rabbitmq;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.MessagePublishMode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RabbitBrokerMessageSenderTest {

    private final RabbitTemplate rabbitTemplate = reliableRabbitTemplate();
    private final RabbitBrokerMessageSender sender = new RabbitBrokerMessageSender(rabbitTemplate, Duration.ofSeconds(3));

    @Test
    void sendsPlatformMessageWithScopeAndNoApp() {
        completeConfirmWithAck();
        MessageEnvelope envelope = new MessageEnvelope(io.saasforge.security.ExecutionScope.PLATFORM,
                "msg-1", "domain-event", "key", MessageBrokerType.RABBITMQ, 1L, null, "trace-1", Map.of(), "{}", Instant.EPOCH, target(null));
        sender.send(envelope, channelWithRabbitDestination("exchange", "routing"));
        var captor = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("exchange"), eq("routing"), captor.capture(), any(CorrelationData.class));
        assertThat(captor.getValue().getMessageProperties().getHeaders()).containsEntry("executionScope", "PLATFORM").containsEntry("tenantId", "1").doesNotContainKey("sourceAppId");
    }

    @Test
    void sendsEnvelopeToExchangeAndRoutingKeyWithHeaders() {
        completeConfirmWithAck();

        sender.send(envelope(), channelWithRabbitDestination("saasforge.domain", "event.domain"));

        ArgumentCaptor<Message> messageCaptor = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("saasforge.domain"), eq("event.domain"), messageCaptor.capture(), any(CorrelationData.class));
        Message message = messageCaptor.getValue();
        assertThat(new String(message.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"ok\":true}");
        assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(message.getMessageProperties().getMessageId()).isEqualTo("msg-1");
        Object messageId = message.getMessageProperties().getHeader("messageId");
        Object messageKey = message.getMessageProperties().getHeader("messageKey");
        Object eventType = message.getMessageProperties().getHeader("eventType");
        assertThat(messageId).isEqualTo("msg-1");
        assertThat(messageKey).isEqualTo("event-1:listener");
        assertThat(eventType).isEqualTo("order-paid");
    }

    @Test
    void identifiesRabbitMqAsItsBrokerType() {
        assertThat(sender.brokerType()).isEqualTo(MessageBrokerType.RABBITMQ);
    }

    @Test
    void rejectsCustomTransportHeadersBeforeBrokerSend() {
        assertThatThrownBy(() -> new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "msg-1", "domain-event", "key", MessageBrokerType.RABBITMQ,
                101L, 1L, "trace-1", Map.of("sourceAppId", "forged"), "{}", Instant.EPOCH, target(1L)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reserved message header");
    }

    @Test
    void throwsWhenPublisherConfirmIsNack() {
        completeConfirm(false, "broker nack", null);

        assertThatThrownBy(() -> sender.send(envelope(), channelWithRabbitDestination("saasforge.domain", "event.domain")))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("broker nack");
    }

    @Test
    void throwsWhenMandatoryPublishIsReturnedAsUnroutable() {
        completeConfirm(true, null, "NO_ROUTE");

        assertThatThrownBy(() -> sender.send(envelope(), channelWithRabbitDestination("saasforge.domain", "event.domain")))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("NO_ROUTE");
    }

    @Test
    void rejectsTemplateWithoutCorrelatedPublisherConfirms() {
        RabbitTemplate template = rabbitTemplateWithPublisherSettings(true, true, true);

        assertThatThrownBy(() -> new RabbitBrokerMessageSender(template, Duration.ofSeconds(3)))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("correlated mode");
    }

    @Test
    void rejectsTemplateWithoutPublisherReturns() {
        RabbitTemplate template = rabbitTemplateWithPublisherSettings(true, false, false);

        assertThatThrownBy(() -> new RabbitBrokerMessageSender(template, Duration.ofSeconds(3)))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("publisher returns");
    }

    private void completeConfirmWithAck() {
        completeConfirm(true, null, null);
    }

    private void completeConfirm(boolean ack, String reason, String returnReason) {
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(3);
            if (returnReason != null) {
                correlationData.setReturned(new ReturnedMessage(
                        invocation.getArgument(2), 312, returnReason, invocation.getArgument(0), invocation.getArgument(1)
                ));
            }
            correlationData.getFuture().complete(new CorrelationData.Confirm(ack, reason));
            return null;
        }).when(rabbitTemplate).send(any(String.class), any(String.class), any(Message.class), any(CorrelationData.class));
    }

    private static io.saasforge.messaging.core.MessageTargetReference target(Long app) {
        return new io.saasforge.messaging.core.MessageTargetReference(app == null ? io.saasforge.metadata.MetadataOwner.global() : io.saasforge.metadata.MetadataOwner.app(app), 301L, 101L, 102L);
    }

    private static MessageEnvelope envelope() {
        return new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "msg-1",
                "domain-event",
                "event-1:listener",
                MessageBrokerType.RABBITMQ,
                101L,
                1L,
                "trace-1",
                Map.of("eventType", "order-paid"),
                "{\"ok\":true}",
                Instant.parse("2026-07-23T10:15:30Z"), target(1L));
    }

    private static MessageChannel channelWithRabbitDestination(String exchange, String routingKey) {
        return new MessageChannel(
                "domain-event", MessageBrokerType.RABBITMQ, MessagePublishMode.DIRECT,
                new MessageDestination(Map.of("exchange", exchange, "routing-key", routingKey))
        );
    }

    private static RabbitTemplate reliableRabbitTemplate() {
        return rabbitTemplateWithPublisherSettings(true, false, true);
    }

    private static RabbitTemplate rabbitTemplateWithPublisherSettings(
            boolean publisherConfirms,
            boolean simplePublisherConfirms,
            boolean publisherReturns
    ) {
        RabbitTemplate template = mock(RabbitTemplate.class);
        ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
        when(template.getConnectionFactory()).thenReturn(connectionFactory);
        when(connectionFactory.getPublisherConnectionFactory()).thenReturn(connectionFactory);
        when(connectionFactory.isPublisherConfirms()).thenReturn(publisherConfirms);
        when(connectionFactory.isSimplePublisherConfirms()).thenReturn(simplePublisherConfirms);
        when(connectionFactory.isPublisherReturns()).thenReturn(publisherReturns);
        return template;
    }
}
