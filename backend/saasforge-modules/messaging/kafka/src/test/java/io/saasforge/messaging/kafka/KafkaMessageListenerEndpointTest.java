package io.saasforge.messaging.kafka;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.MessageTransportHeaders;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.port.MessageReceiver;
import io.saasforge.security.ExecutionScope;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class KafkaMessageListenerEndpointTest {
    static ResolvedSubscription subscription() {
        var owner = MetadataOwner.app(11L);
        var ref = new MessageTargetReference(owner, 301L, 101L, 102L);
        var target = new ResolvedMessageTarget(ref, new MessageChannel("async-job", MessageBrokerType.KAFKA,
                MessagePublishMode.RELIABLE_OUTBOX, new MessageDestination(Map.of("topic", "jobs"))), owner,
                KafkaBrokerClientFactoryTest.access(101L, 102L, "broker:9092", "PLAINTEXT", "NONE", io.saasforge.messaging.core.config.BrokerCredentials.none()).settings());
        var settings = new SubscriptionSettings("worker", "stable", null, null, MessagingInitialPosition.EARLIEST, 1);
        var root = new MessagingSubscription(401L, owner, "jobs", "Jobs", "workers", MessagingConfigurationStatus.ACTIVE,
                402L, 1L, 1L, 9001L, Instant.EPOCH, 9001L, Instant.EPOCH);
        return new ResolvedSubscription(root, new MessagingSubscriptionRevision(402L, owner, 401L, 1L,
                new BindingRevisionReference(owner, 301L), 101L, "workers", settings, "app-11-sub-401-stable", null, 9001L, Instant.EPOCH), target);
    }
    private MessageEnvelope frame() {
        return new MessageEnvelope(ExecutionScope.APP, "message", "async-job", "key", MessageBrokerType.KAFKA, 2L, 11L,
                "trace", Map.of("eventType", "test"), "{}", Instant.EPOCH, subscription().target().reference());
    }
    private ConsumerRecord<String, String> record(String topic) {
        var record = new ConsumerRecord<String, String>(topic, 0, 1L, "key", "{}");
        MessageTransportHeaders.transportHeaders(frame()).forEach((key, value) -> record.headers().add(key, value.getBytes(StandardCharsets.UTF_8)));
        return record;
    }
    @Test void reconstructsEnvelopeAndPassesTheActualHandleIdentity() {
        var sub = subscription(); var receiver = mock(MessageReceiver.class);
        new KafkaMessageListenerEndpoint(sub, receiver).receive(record("jobs"));
        verify(receiver).receive(frame(), sub.receiveContext());
    }
    @Test void refusesMalformedLegacyAndWrongTopicRecordsBeforeDispatch() {
        var receiver = mock(MessageReceiver.class); var endpoint = new KafkaMessageListenerEndpoint(subscription(), receiver);
        assertThatThrownBy(() -> endpoint.receive(record("other"))).isInstanceOf(IllegalArgumentException.class);
        var record = record("jobs"); record.headers().remove("messagingProtocol");
        assertThatThrownBy(() -> endpoint.receive(record)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(receiver);
    }
    @Test void refusesAHandleWhoseConnectionRevisionDoesNotMatchTheActualSubscription() {
        var factory = new KafkaBrokerClientFactory();
        assertThatThrownBy(() -> factory.openConsumer(KafkaBrokerClientFactoryTest.access(101L, 999L, "broker:9092", "PLAINTEXT", "NONE", io.saasforge.messaging.core.config.BrokerCredentials.none()), subscription(), (frame, source) -> { }))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void preservesDurableGroupAndOffsetWhileClientsChangeRevisions() {
        var sub = subscription(); var factory = new KafkaBrokerClientFactory();
        var props = factory.consumerProperties(KafkaBrokerClientFactoryTest.access(101L, 102L, "broker:9092", "PLAINTEXT", "NONE", io.saasforge.messaging.core.config.BrokerCredentials.none()), sub);
        assertThat(props).containsEntry("group.id", "app-11-sub-401-stable").containsEntry("auto.offset.reset", "earliest").containsEntry("enable.auto.commit", false);
        try (var handle = factory.openConsumer(KafkaBrokerClientFactoryTest.access(101L, 102L, "broker:9092", "PLAINTEXT", "NONE", io.saasforge.messaging.core.config.BrokerCredentials.none()), sub, (frame, source) -> { })) {
            assertThat(handle.isReady()).isFalse();
        }
    }
    @Test void rabbitMetadataNamesAreStillPublisherHeadersOnKafka() {
        var message = record("jobs");
        message.headers().add("x-delivery-count", "publisher-owned".getBytes(StandardCharsets.UTF_8));
        var received = new java.util.concurrent.atomic.AtomicReference<MessageEnvelope>();
        new KafkaMessageListenerEndpoint(subscription(), (envelope, source) -> received.set(envelope)).receive(message);
        assertThat(received.get().headers()).containsExactlyInAnyOrderEntriesOf(
                Map.of("eventType", "test", "x-delivery-count", "publisher-owned"));
    }

}
