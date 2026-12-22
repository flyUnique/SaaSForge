package io.saasforge.messaging.rocketmq;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.port.BrokerMessageSender;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class RocketMqBrokerMessageSender implements BrokerMessageSender {

    private final DefaultMQProducer producer;
    private final long sendTimeoutMillis;

    public RocketMqBrokerMessageSender(DefaultMQProducer producer, long sendTimeoutMillis) {
        this.producer = Objects.requireNonNull(producer, "producer must not be null");
        if (sendTimeoutMillis <= 0) {
            throw new IllegalArgumentException("sendTimeoutMillis must be positive");
        }
        this.sendTimeoutMillis = sendTimeoutMillis;
    }

    @Override
    public MessageBrokerType brokerType() {
        return MessageBrokerType.ROCKETMQ;
    }

    @Override
    public void send(MessageEnvelope envelope, MessageChannel channel) {
        MessageEnvelope effectiveEnvelope = Objects.requireNonNull(envelope, "envelope must not be null");
        MessageChannel effectiveChannel = Objects.requireNonNull(channel, "channel must not be null");
        Message message = toMessage(effectiveEnvelope, effectiveChannel);
        try {
            SendResult result = producer.send(message, sendTimeoutMillis);
            if (result == null || result.getSendStatus() != SendStatus.SEND_OK) {
                throw new MessageException("RocketMQ send failed with status "
                        + (result == null ? "null" : result.getSendStatus()));
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new MessageException("RocketMQ send interrupted", exception);
        } catch (MessageException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new MessageException("RocketMQ send failed", exception);
        }
    }

    private static Message toMessage(MessageEnvelope envelope, MessageChannel channel) {
        Message message = new Message(
                channel.destination().require("topic"),
                channel.destination().require("tag"),
                envelope.messageKey(),
                envelope.payload().getBytes(StandardCharsets.UTF_8)
        );
        io.saasforge.messaging.core.MessageTransportHeaders.transportHeaders(envelope).forEach(message::putUserProperty);
        String delayLevel = channel.destination().values().get("delay-level");
        if (delayLevel != null && !delayLevel.isBlank()) {
            int level;
            try {
                level = Integer.parseInt(delayLevel);
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("invalid RocketMQ delay-level " + delayLevel, exception);
            }
            if (level < 0) {
                throw new IllegalArgumentException("RocketMQ delay-level must not be negative");
            }
            message.setDelayTimeLevel(level);
        }
        return message;
    }
}
