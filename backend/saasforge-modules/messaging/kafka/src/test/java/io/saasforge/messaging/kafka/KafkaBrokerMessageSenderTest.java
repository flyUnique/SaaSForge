package io.saasforge.messaging.kafka;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishMode;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KafkaBrokerMessageSenderTest {

    private final KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
    private final KafkaBrokerMessageSender sender = new KafkaBrokerMessageSender(kafkaTemplate);

    @Test
    void sendsPlatformMessageWithScopeAndNoApp() {
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        MessageEnvelope envelope = new MessageEnvelope(io.saasforge.security.ExecutionScope.PLATFORM,
                "msg-1", "domain-event", "key", MessageBrokerType.KAFKA, 1L, null, "trace-1", Map.of(), "{}", Instant.EPOCH, target(null));
        sender.send(envelope, channelWithKafkaTopic("topic"));
        var captor = producerRecordCaptor();
        verify(kafkaTemplate).send(captor.capture());
        assertThat(new String(captor.getValue().headers().lastHeader("executionScope").value(), StandardCharsets.UTF_8)).isEqualTo("PLATFORM");
        assertThat(captor.getValue().headers().lastHeader("sourceAppId")).isNull();
    }

    @Test
    void sendsEnvelopeToConfiguredKafkaTopicWithHeaders() {
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));

        sender.send(envelope(), channelWithKafkaTopic("saasforge-domain-event"));

        ArgumentCaptor<ProducerRecord<String, String>> captor = producerRecordCaptor();
        verify(kafkaTemplate).send(captor.capture());
        ProducerRecord<String, String> record = captor.getValue();
        assertThat(record.topic()).isEqualTo("saasforge-domain-event");
        assertThat(new String(record.headers().lastHeader("connectionId").value(), StandardCharsets.UTF_8)).isEqualTo("101");
        assertThat(record.key()).isEqualTo("event-1:listener");
        assertThat(record.value()).isEqualTo("{\"ok\":true}");
        assertThat(new String(record.headers().lastHeader("eventType").value(), StandardCharsets.UTF_8)).isEqualTo("order-paid");
        assertThat(new String(record.headers().lastHeader("messageId").value(), StandardCharsets.UTF_8)).isEqualTo("msg-1");
    }

    @Test
    void propagatesFailedKafkaSendFuture() {
        RuntimeException brokerFailure = new RuntimeException("broker unavailable");
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.failedFuture(brokerFailure));

        assertThatThrownBy(() -> sender.send(envelope(), channelWithKafkaTopic("saasforge-domain-event")))
                .isInstanceOf(CompletionException.class)
                .hasCause(brokerFailure);
    }

    @Test
    void identifiesKafkaAsItsBrokerType() {
        assertThat(sender.brokerType()).isEqualTo(MessageBrokerType.KAFKA);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static ArgumentCaptor<ProducerRecord<String, String>> producerRecordCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(ProducerRecord.class);
    }

    private static io.saasforge.messaging.core.MessageTargetReference target(Long app) {
        return new io.saasforge.messaging.core.MessageTargetReference(app == null ? io.saasforge.metadata.MetadataOwner.global() : io.saasforge.metadata.MetadataOwner.app(app), 301L, 101L, 102L);
    }

    private static MessageEnvelope envelope() {
        return new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "msg-1",
                "domain-event",
                "event-1:listener",
                MessageBrokerType.KAFKA,
                2L,
                1L,
                "trace-1",
                Map.of("eventType", "order-paid"),
                "{\"ok\":true}",
                Instant.EPOCH, target(1L));
    }

    private static MessageChannel channelWithKafkaTopic(String topic) {
        return new MessageChannel(
                "domain-event",
                MessageBrokerType.KAFKA,
                MessagePublishMode.DIRECT,
                new MessageDestination(Map.of("topic", topic))
        );
    }
}
