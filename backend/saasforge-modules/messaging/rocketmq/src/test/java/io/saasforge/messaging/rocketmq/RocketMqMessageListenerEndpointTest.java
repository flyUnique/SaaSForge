package io.saasforge.messaging.rocketmq;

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
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class RocketMqMessageListenerEndpointTest {
    static ResolvedSubscription subscription() {
        var owner = MetadataOwner.app(11L);
        var ref = new MessageTargetReference(owner, 301L, 101L, 102L);
        var target = new ResolvedMessageTarget(ref, new MessageChannel("async-job", MessageBrokerType.ROCKETMQ,
                MessagePublishMode.RELIABLE_OUTBOX, new MessageDestination(Map.of("topic", "jobs", "tag", "work"))), owner,
                RocketMqBrokerClientFactoryTest.access(101L, 102L, "broker:9876").settings());
        var settings = new SubscriptionSettings("worker", "stable", null, null, MessagingInitialPosition.EARLIEST, 1);
        var root = new MessagingSubscription(401L, owner, "jobs", "Jobs", "workers", MessagingConfigurationStatus.ACTIVE,
                402L, 1L, 1L, 9001L, Instant.EPOCH, 9001L, Instant.EPOCH);
        return new ResolvedSubscription(root, new MessagingSubscriptionRevision(402L, owner, 401L, 1L,
                new BindingRevisionReference(owner, 301L), 101L, "workers", settings, "app-11-sub-401-stable", null, 9001L, Instant.EPOCH), target);
    }
    private MessageEnvelope frame() {
        return new MessageEnvelope(ExecutionScope.APP, "message", "async-job", "key", MessageBrokerType.ROCKETMQ, 2L, 11L,
                "trace", Map.of("eventType", "test"), "{}", Instant.EPOCH, subscription().target().reference());
    }
    private MessageExt record(String topic) {
        var record = new MessageExt(); record.setTopic(topic); record.setBody("{}".getBytes(StandardCharsets.UTF_8));
        MessageTransportHeaders.transportHeaders(frame()).forEach(record::putUserProperty);
        return record;
    }
    @Test void reconstructsEnvelopeAndPassesTheActualHandleIdentity() {
        var sub = subscription(); var receiver = mock(MessageReceiver.class);
        new RocketMqMessageListenerEndpoint(sub, receiver).receive(record("jobs"));
        verify(receiver).receive(frame(), sub.receiveContext());
    }
    @Test void refusesMalformedLegacyAndWrongTopicRecordsBeforeDispatch() {
        var receiver = mock(MessageReceiver.class); var endpoint = new RocketMqMessageListenerEndpoint(subscription(), receiver);
        assertThatThrownBy(() -> endpoint.receive(record("other"))).isInstanceOf(IllegalArgumentException.class);
        var record = record("jobs"); record.getProperties().remove("messagingProtocol");
        assertThatThrownBy(() -> endpoint.receive(record)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(receiver);
    }
    @Test void preservesDurableGroupAndFirstOffsetAcrossClientChanges() {
        var sub = subscription(); var factory = new RocketMqBrokerClientFactory();
        var sdk = factory.consumer(RocketMqBrokerClientFactoryTest.access(101L, 102L, "broker:9876"), sub);
        assertThat(sdk.getConsumerGroup()).isEqualTo("app-11-sub-401-stable");
        assertThat(sdk.getConsumeFromWhere()).isEqualTo(org.apache.rocketmq.common.consumer.ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        try (var handle = factory.openConsumer(RocketMqBrokerClientFactoryTest.access(101L, 102L, "broker:9876"), sub, (frame, source) -> { })) {
            assertThat(handle.isReady()).isFalse();
        }
    }
    @Test void nativeRetryPropertiesDoNotChangePublisherIdentityAndRabbitNamesRemainCustom() {
        var message = record("jobs");
        message.getProperties().put(org.apache.rocketmq.common.message.MessageConst.PROPERTY_RECONSUME_TIME, "3");
        message.getProperties().put(org.apache.rocketmq.common.message.MessageConst.PROPERTY_RETRY_TOPIC, "jobs");
        message.putUserProperty("x-delivery-count", "publisher-owned");
        var received = new java.util.concurrent.atomic.AtomicReference<MessageEnvelope>();
        new RocketMqMessageListenerEndpoint(subscription(), (envelope, source) -> received.set(envelope)).receive(message);
        assertThat(received.get().headers()).containsExactlyInAnyOrderEntriesOf(
                Map.of("eventType", "test", "x-delivery-count", "publisher-owned"));
    }

}
