package io.saasforge.messaging.rabbitmq;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageTransportHeaders;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.port.MessageReceiver;
import org.springframework.amqp.core.Message;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;

final class RabbitMessageListenerEndpoint {
    private final ResolvedSubscription subscription;
    private final MessageReceiver receiver;
    RabbitMessageListenerEndpoint(ResolvedSubscription subscription, MessageReceiver receiver) { this.subscription = subscription; this.receiver = receiver; }
    void receive(Message message) {
        var properties = message.getMessageProperties(); var destination = subscription.target().channel().destination();
        if (!subscription.revision().physicalQueue().equals(properties.getConsumerQueue())
                || !destination.require("exchange").equals(properties.getReceivedExchange())
                || !destination.require("routing-key").equals(properties.getReceivedRoutingKey())) {
            throw new IllegalArgumentException("RabbitMQ message arrived on an unexpected destination");
        }
        var headers = new LinkedHashMap<String, String>();
        properties.getHeaders().forEach((key, value) -> {
            if (value == null) throw new IllegalArgumentException("invalid RabbitMQ transport header");
            headers.put(key, value.toString());
        });
        receiver.receive(MessageTransportHeaders.envelope(MessageBrokerType.RABBITMQ, headers, new String(message.getBody(), StandardCharsets.UTF_8)), subscription.receiveContext());
    }
}
