package io.saasforge.messaging.kafka;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.port.BrokerMessageSender;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class KafkaBrokerMessageSender implements BrokerMessageSender {

    private final KafkaTemplate<String, String> kafkaTemplate;

    public KafkaBrokerMessageSender(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = Objects.requireNonNull(kafkaTemplate, "kafkaTemplate must not be null");
    }

    @Override
    public MessageBrokerType brokerType() {
        return MessageBrokerType.KAFKA;
    }

    @Override
    public void send(MessageEnvelope envelope, MessageChannel channel) {
        kafkaTemplate.send(record(envelope, channel)).join();
    }

    static ProducerRecord<String, String> record(MessageEnvelope envelope, MessageChannel channel) {
        MessageEnvelope effectiveEnvelope = Objects.requireNonNull(envelope, "envelope must not be null");
        MessageChannel effectiveChannel = Objects.requireNonNull(channel, "channel must not be null");
        ProducerRecord<String, String> record = new ProducerRecord<>(
                effectiveChannel.destination().require("topic"),
                effectiveEnvelope.messageKey(),
                effectiveEnvelope.payload()
        );
        io.saasforge.messaging.core.MessageTransportHeaders.transportHeaders(effectiveEnvelope)
                .forEach((key, value) -> addHeader(record, key, value));
        return record;
    }

    private static void addHeader(ProducerRecord<String, String> record, String key, String value) {
        record.headers().add(key, value.getBytes(StandardCharsets.UTF_8));
    }
}
