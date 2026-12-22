package io.saasforge.messaging.rabbitmq;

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
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class RabbitMessageListenerEndpointTest {
    static ResolvedSubscription subscription() {
        var owner = MetadataOwner.app(11L);
        var ref = new MessageTargetReference(owner, 301L, 101L, 102L);
        var target = new ResolvedMessageTarget(ref, new MessageChannel("async-job", MessageBrokerType.RABBITMQ,
                MessagePublishMode.RELIABLE_OUTBOX, new MessageDestination(Map.of("exchange", "jobs", "routing-key", "work"))), owner,
                RabbitBrokerClientFactoryTest.access(101L, "broker:5672", "user", "password").settings());
        var settings = new SubscriptionSettings("worker", null, "stable", "work", MessagingInitialPosition.NONE, 1);
        var root = new MessagingSubscription(401L, owner, "jobs", "Jobs", "workers", MessagingConfigurationStatus.ACTIVE,
                402L, 1L, 1L, 9001L, Instant.EPOCH, 9001L, Instant.EPOCH);
        return new ResolvedSubscription(root, new MessagingSubscriptionRevision(402L, owner, 401L, 1L,
                new BindingRevisionReference(owner, 301L), 101L, "workers", settings, null, "app-11-sub-401-stable", 9001L, Instant.EPOCH), target);
    }
    private MessageEnvelope frame() {
        return new MessageEnvelope(ExecutionScope.APP, "message", "async-job", "key", MessageBrokerType.RABBITMQ, 2L, 11L,
                "trace", Map.of("eventType", "test"), "{}", Instant.EPOCH, subscription().target().reference());
    }
    private Message record(String queue) {
        var properties = new MessageProperties(); properties.setConsumerQueue(queue); properties.setReceivedExchange("jobs"); properties.setReceivedRoutingKey("work");
        MessageTransportHeaders.transportHeaders(frame()).forEach(properties::setHeader);
        return new Message("{}".getBytes(StandardCharsets.UTF_8), properties);
    }
    @Test void reconstructsEnvelopeAndPassesTheActualHandleIdentity() {
        var sub = subscription(); var receiver = mock(MessageReceiver.class);
        new RabbitMessageListenerEndpoint(sub, receiver).receive(record("app-11-sub-401-stable"));
        verify(receiver).receive(frame(), sub.receiveContext());
    }
    @Test void refusesMalformedLegacyAndWrongTopicRecordsBeforeDispatch() {
        var receiver = mock(MessageReceiver.class); var endpoint = new RabbitMessageListenerEndpoint(subscription(), receiver);
        assertThatThrownBy(() -> endpoint.receive(record("other"))).isInstanceOf(IllegalArgumentException.class);
        var record = record("app-11-sub-401-stable"); record.getMessageProperties().getHeaders().remove("messagingProtocol");
        assertThatThrownBy(() -> endpoint.receive(record)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(receiver);
    }
    @Test void preservesBrokerMetadataAndPreviouslyAcceptedPublisherHeadersForHandlers() {
        var message = record("app-11-sub-401-stable");
        var properties = message.getMessageProperties();
        properties.setHeader("x-delivery-count", 3L);
        properties.setHeader("x-acquired-count", 4L);
        properties.setHeader("x-death", java.util.List.of(Map.of("queue", "retry", "count", 2L)));
        for (String prefix : java.util.List.of("x-first-death-", "x-last-death-")) {
            for (String suffix : java.util.List.of("queue", "exchange", "reason")) properties.setHeader(prefix + suffix, "broker");
        }
        properties.setHeader("x-death-custom", "publisher");
        properties.setHeader("x-delivery-count-custom", "publisher");
        var receiver = new java.util.concurrent.atomic.AtomicReference<MessageEnvelope>();
        new RabbitMessageListenerEndpoint(subscription(), (envelope, source) -> receiver.set(envelope)).receive(message);
        assertThat(receiver.get().headers()).hasSize(12);
        properties.getHeaders().forEach((name, value) -> {
            if (!MessageTransportHeaders.isReserved(name)) {
                assertThat(receiver.get().headers()).containsEntry(name, value.toString());
            }
        });
    }

}
