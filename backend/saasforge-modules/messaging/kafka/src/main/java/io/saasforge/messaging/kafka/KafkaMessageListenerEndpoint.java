package io.saasforge.messaging.kafka;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageTransportHeaders;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.port.MessageReceiver;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

final class KafkaMessageListenerEndpoint {
    private final ResolvedSubscription subscription;
    private final MessageReceiver receiver;
    KafkaMessageListenerEndpoint(ResolvedSubscription subscription, MessageReceiver receiver) {
        this.subscription = Objects.requireNonNull(subscription);
        this.receiver = Objects.requireNonNull(receiver);
    }
    void receive(ConsumerRecord<String, String> record) {
        if (!subscription.target().channel().destination().require("topic").equals(record.topic())) {
            throw new IllegalArgumentException("Kafka record arrived on an unexpected Topic");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        record.headers().forEach(header -> {
            if (header.value() == null || headers.putIfAbsent(header.key(), new String(header.value(), StandardCharsets.UTF_8)) != null) {
                throw new IllegalArgumentException("invalid or duplicate Kafka transport header");
            }
        });
        receiver.receive(MessageTransportHeaders.envelope(MessageBrokerType.KAFKA, headers, record.value()), subscription.receiveContext());
    }
}
