package io.saasforge.messaging.rabbitmq;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.port.BrokerMessageSender;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class RabbitBrokerMessageSender implements BrokerMessageSender {

    private static final Duration DEFAULT_CONFIRM_TIMEOUT = Duration.ofSeconds(5);

    private final RabbitTemplate rabbitTemplate;
    private final Duration publisherConfirmTimeout;

    public RabbitBrokerMessageSender(RabbitTemplate rabbitTemplate) {
        this(rabbitTemplate, DEFAULT_CONFIRM_TIMEOUT);
    }

    public RabbitBrokerMessageSender(RabbitTemplate rabbitTemplate, Duration publisherConfirmTimeout) {
        this.rabbitTemplate = Objects.requireNonNull(rabbitTemplate, "rabbitTemplate must not be null");
        this.publisherConfirmTimeout = requirePositive(publisherConfirmTimeout, "publisherConfirmTimeout");
        validateReliablePublisherConfiguration(this.rabbitTemplate.getConnectionFactory());
        this.rabbitTemplate.setMandatory(true);
    }

    @Override
    public MessageBrokerType brokerType() {
        return MessageBrokerType.RABBITMQ;
    }

    @Override
    public void send(MessageEnvelope envelope, MessageChannel channel) {
        MessageEnvelope effectiveEnvelope = Objects.requireNonNull(envelope, "envelope must not be null");
        MessageChannel effectiveChannel = Objects.requireNonNull(channel, "channel must not be null");
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setMessageId(effectiveEnvelope.messageId());
        effectiveEnvelope.headers().forEach(properties::setHeader);
        addEnvelopeHeaders(properties, effectiveEnvelope);
        Message message = new Message(effectiveEnvelope.payload().getBytes(StandardCharsets.UTF_8), properties);
        String exchange = effectiveChannel.destination().require("exchange");
        String routingKey = effectiveChannel.destination().require("routing-key");
        CorrelationData correlationData = new CorrelationData(effectiveEnvelope.messageId());
        rabbitTemplate.send(exchange, routingKey, message, correlationData);
        awaitPublisherConfirm(correlationData);
    }

    private void awaitPublisherConfirm(CorrelationData correlationData) {
        try {
            CorrelationData.Confirm confirm = correlationData.getFuture()
                    .get(publisherConfirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
            if (confirm == null || !confirm.isAck()) {
                throw new MessageException("RabbitMQ publisher confirm failed: " + confirmReason(confirm));
            }
            ReturnedMessage returned = correlationData.getReturned();
            if (returned != null) {
                throw new MessageException("RabbitMQ returned unroutable message: " + returned.getReplyText());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new MessageException("interrupted while waiting for RabbitMQ publisher confirm", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new MessageException("failed to wait for RabbitMQ publisher confirm", ex);
        }
    }

    private static String confirmReason(CorrelationData.Confirm confirm) {
        if (confirm == null || confirm.getReason() == null || confirm.getReason().isBlank()) {
            return "nack";
        }
        return confirm.getReason();
    }

    private static void validateReliablePublisherConfiguration(ConnectionFactory connectionFactory) {
        ConnectionFactory effectiveConnectionFactory = Objects.requireNonNull(
                connectionFactory, "RabbitTemplate connectionFactory must not be null"
        );
        ConnectionFactory publisherConnectionFactory = effectiveConnectionFactory.getPublisherConnectionFactory();
        if (publisherConnectionFactory != null) {
            effectiveConnectionFactory = publisherConnectionFactory;
        }
        if (!effectiveConnectionFactory.isPublisherConfirms()
                || effectiveConnectionFactory.isSimplePublisherConfirms()) {
            throw new MessageException("RabbitMQ publisher confirms must use correlated mode");
        }
        if (!effectiveConnectionFactory.isPublisherReturns()) {
            throw new MessageException("RabbitMQ publisher returns must be enabled");
        }
    }

    private static void addEnvelopeHeaders(MessageProperties properties, MessageEnvelope envelope) {
        io.saasforge.messaging.core.MessageTransportHeaders.transportHeaders(envelope).forEach(properties::setHeader);
    }

    private static Duration requirePositive(Duration value, String name) {
        Duration duration = Objects.requireNonNull(value, name + " must not be null");
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return duration;
    }
}
