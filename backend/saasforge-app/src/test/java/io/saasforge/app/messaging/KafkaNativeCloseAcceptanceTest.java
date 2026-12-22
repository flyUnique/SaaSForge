package io.saasforge.app.messaging;

import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.kafka.KafkaBrokerClientFactory;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KafkaNativeCloseAcceptanceTest {
    @Test
    void cannotReportClosedBeforeTheOriginalListenerExits() throws Exception {
        try (var broker = RealBrokerFixture.concurrentCluster("kafka")) {
            String topic = "native_close";
            broker.createTopic(topic);
            var owner = MetadataOwner.app(11L);
            var settings = new KafkaConnectionSettings(List.of(broker.address()), "PLAINTEXT", "NONE", Duration.ofSeconds(5));
            var ref = new MessageTargetReference(owner, 301L, 101L, 102L);
            var channel = new MessageChannel("native-close", MessageBrokerType.KAFKA, MessagePublishMode.DIRECT,
                    new MessageDestination(Map.of("topic", topic)));
            var target = new ResolvedMessageTarget(ref, channel, owner, settings);
            var root = new MessagingSubscription(401L, owner, "native-close", "Native close", "workers",
                    MessagingConfigurationStatus.ACTIVE, 402L, 1L, 1L, 9001L, Instant.EPOCH, 9001L, Instant.EPOCH);
            var body = new MessagingSubscriptionRevision(402L, owner, 401L, 1L, new BindingRevisionReference(owner, 301L),
                    101L, "workers", new SubscriptionSettings("worker", "native-close", null, null, MessagingInitialPosition.EARLIEST, 1),
                    "app-11-sub-401-native-close", null, 9001L, Instant.EPOCH);
            var access = new ConnectionAccess(101L, 102L, owner, settings, BrokerCredentials::none);
            var factory = new KafkaBrokerClientFactory();
            var entered = new CountDownLatch(1);
            var leave = new CountDownLatch(1);
            var consumer = factory.openConsumer(access, new ResolvedSubscription(root, body, target), (frame, source) -> {
                entered.countDown();
                try {
                    if (!leave.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("fixture listener latch expired");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("fixture listener interrupted");
                }
            });
            try (var producer = factory.openProducer(access)) {
                consumer.startPolling();
                producer.send(new MessageEnvelope(ExecutionScope.APP, "message", "native-close", "key",
                        MessageBrokerType.KAFKA, 1L, 11L, "trace", Map.of(), "{}", Instant.EPOCH, ref), channel);
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                consumer.stopPolling();
                assertThat(consumer.awaitQuiescence(Duration.ofMillis(25))).isFalse();
                assertThatThrownBy(consumer::close).hasMessage("MESSAGING_KAFKA_LISTENER_STOP_PENDING");
            } finally {
                leave.countDown();
                consumer.stopPolling();
                assertThat(consumer.awaitQuiescence(Duration.ofSeconds(5))).isTrue();
                consumer.close();
            }
        }
    }
}
