package io.saasforge.messaging.kafka;

import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.KafkaAuthentication;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerConsumerHandle;
import io.saasforge.messaging.port.BrokerProducerHandle;
import io.saasforge.messaging.port.BrokerProbeHandle;
import io.saasforge.messaging.port.MessageReceiver;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.common.config.types.Password;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.event.ConcurrentContainerStoppedEvent;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.util.backoff.FixedBackOff;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Every SDK factory owns exactly one persisted connection revision. */
public final class KafkaBrokerClientFactory implements BrokerClientFactory {
    @Override public MessageBrokerType brokerType() { return MessageBrokerType.KAFKA; }
    @Override public java.util.Optional<io.saasforge.messaging.core.config.MessagingBrokerCapabilities> capabilities() {
        return java.util.Optional.of(new io.saasforge.messaging.core.config.MessagingBrokerCapabilities(brokerType(),java.util.Set.of(io.saasforge.messaging.core.config.MessagingCredentialKind.NONE,io.saasforge.messaging.core.config.MessagingCredentialKind.USERNAME_PASSWORD),
                java.util.List.of("NONE","PLAIN","SCRAM-SHA-256","SCRAM-SHA-512"),true,"JVM_DEFAULT_TRUST_WITH_HOSTNAME_VERIFICATION"));
    }

    Map<String, Object> clientProperties(ConnectionAccess access, String role) {
        validate(access.settings());
        var settings = (KafkaConnectionSettings) access.settings();
        return access.withMaterial(credentials -> clientProperties(access, role, settings, credentials));
    }

    private Map<String, Object> clientProperties(ConnectionAccess access, String role, KafkaConnectionSettings settings,
            BrokerCredentials credentials) {
        if (credentials.kind() != settings.credentialKind()) throw new IllegalArgumentException("Kafka credential kind mismatch");
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("bootstrap.servers", settings.endpoints());
        props.put("client.id", "mq-" + access.connectionId() + "-" + access.revisionId() + "-" + role);
        props.put("security.protocol", settings.securityProtocol().name());
        props.put("request.timeout.ms", Math.toIntExact(settings.timeout().toMillis()));
        props.put("ssl.endpoint.identification.algorithm", "https");
        if (settings.securityProtocol().name().endsWith("SSL")) {
            props.put("ssl.engine.factory.class", KafkaConnectionGenerationSslFactory.class);
            props.put(KafkaCredentialGenerationCallback.GENERATION_CHECK, access.checkGeneration());
        }
        if (settings.authentication() != KafkaAuthentication.NONE) {
            props.put("sasl.client.callback.handler.class", KafkaCredentialGenerationCallback.class);
            props.put(KafkaCredentialGenerationCallback.GENERATION_CHECK, access.checkGeneration());
            props.put("sasl.mechanism", settings.authentication().protocolName());
            String module = settings.authentication() == KafkaAuthentication.PLAIN
                    ? "org.apache.kafka.common.security.plain.PlainLoginModule"
                    : "org.apache.kafka.common.security.scram.ScramLoginModule";
            props.put("sasl.jaas.config", new Password(module + " required username=" + quoted(credentials.principal())
                    + " password=" + quoted(credentials.secret()) + ";"));
        }
        return props;
    }

    private static String quoted(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\"";
    }

    @Override public BrokerProbeHandle openProbe(ConnectionAccess access) {
        validate(access.settings());
        var timeout = access.settings().timeout();
        return new BrokerProbeHandle() {
            private org.apache.kafka.clients.admin.Admin client;
            @Override public void check() {
                access.withMaterial(credentials -> {
                    var properties = clientProperties(access, "probe", (KafkaConnectionSettings) access.settings(), credentials);
                    properties.put("default.api.timeout.ms", Math.toIntExact(timeout.toMillis()));
                    client = org.apache.kafka.clients.admin.Admin.create(properties);
                    try {
                        if (client.describeCluster().nodes().get(timeout.toMillis(), TimeUnit.MILLISECONDS).isEmpty()) {
                            throw new IllegalStateException("Kafka metadata has no Broker");
                        }
                        return null;
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Kafka metadata probe interrupted");
                    } catch (Exception failure) {
                        throw new IllegalStateException("Kafka metadata probe failed");
                    }
                });
            }
            @Override public void close() { if (client != null) client.close(Duration.ZERO); }
        };
    }

    @Override public BrokerProducerHandle openProducer(ConnectionAccess access) {
        validate(access.settings());
        return access.withMaterial(credentials -> openProducer(access, (KafkaConnectionSettings) access.settings(), credentials));
    }

    private BrokerProducerHandle openProducer(ConnectionAccess access, KafkaConnectionSettings settings, BrokerCredentials credentials) {
        var props = clientProperties(access, "producer", settings, credentials);
        props.put("key.serializer", StringSerializer.class);
        props.put("value.serializer", StringSerializer.class);
        props.put("acks", "all");
        props.put("enable.idempotence", true);
        props.put("max.block.ms", settings.timeout().toMillis());
        props.put("delivery.timeout.ms", Math.toIntExact(settings.timeout().plusMillis(1000).toMillis()));
        props.put("linger.ms", 0);
        return producerHandle(new KafkaProducer<>(props), Duration.ofSeconds(Math.max(1, settings.timeout().toSeconds())));
    }

    static BrokerProducerHandle producerHandle(Producer<String, String> producer, Duration closeTimeout) {
        return new BrokerProducerHandle() {
            @Override public void send(MessageEnvelope envelope, MessageChannel channel) {
                var completed = new CompletableFuture<Void>();
                producer.send(KafkaBrokerMessageSender.record(envelope, channel), (metadata,failure) -> {
                    if (failure == null) completed.complete(null);
                    else completed.completeExceptionally(failure);
                });
                try {
                    completed.join();
                } catch (CompletionException failure) {
                    throw new MessageException("MESSAGING_KAFKA_SEND_FAILED");
                }
            }
            // This generation owns the native producer. The registry can retry the exact instance on failure.
            @Override public void close() {
                // The final lease can release on an interrupted sender. Preserve its flag without interrupting SDK cleanup.
                boolean interrupted = Thread.interrupted();
                try { producer.close(closeTimeout); }
                finally { if (interrupted) Thread.currentThread().interrupt(); }
            }
        };
    }

    Map<String, Object> consumerProperties(ConnectionAccess access, ResolvedSubscription subscription) {
        access.requireSubscription(subscription);
        validate(access.settings());
        return access.withMaterial(credentials -> consumerProperties(access, subscription, credentials));
    }

    private Map<String, Object> consumerProperties(ConnectionAccess access, ResolvedSubscription subscription, BrokerCredentials credentials) {
        var props = clientProperties(access, "consumer-" + subscription.root().id(), (KafkaConnectionSettings) access.settings(), credentials);
        props.put("key.deserializer", StringDeserializer.class);
        props.put("value.deserializer", StringDeserializer.class);
        props.put("enable.auto.commit", false);
        props.put("group.id", subscription.revision().physicalGroup());
        props.put("auto.offset.reset", subscription.revision().settings().initialPosition() == MessagingInitialPosition.EARLIEST ? "earliest" : "latest");
        return props;
    }

    @Override public BrokerConsumerHandle openConsumer(ConnectionAccess access, ResolvedSubscription subscription, MessageReceiver receiver) {
        access.requireSubscription(subscription);
        validate(access.settings());
        return access.withMaterial(credentials -> openConsumer(access, subscription, receiver, credentials));
    }

    private BrokerConsumerHandle openConsumer(ConnectionAccess access, ResolvedSubscription subscription,
            MessageReceiver receiver, BrokerCredentials credentials) {
        var props = consumerProperties(access, subscription, credentials);
        var containers = new ContainerProperties(subscription.target().channel().destination().require("topic"));
        containers.setAckMode(ContainerProperties.AckMode.RECORD);
        containers.setSyncCommits(true);
        containers.setShutdownTimeout(Math.min(access.settings().timeout().toMillis(), 5000));
        containers.setStopImmediate(true);
        containers.setPauseImmediate(true);
        var listener = new KafkaMessageListenerEndpoint(subscription, receiver);
        containers.setMessageListener((MessageListener<String, String>) listener::receive);
        var sdk = new ConcurrentMessageListenerContainer<String, String>(new DefaultKafkaConsumerFactory<>(props), containers);
        sdk.setConcurrency(subscription.revision().settings().concurrency());
        sdk.setAutoStartup(false);
        var errors = new DefaultErrorHandler((record, failure) -> {
            throw new IllegalStateException("unified MQ record remains unacknowledged");
        }, new FixedBackOff(1000L, FixedBackOff.UNLIMITED_ATTEMPTS));
        errors.setClassifications(Map.of(), true);
        sdk.setCommonErrorHandler(errors);
        var stopped = new CountDownLatch(1);
        var stopCallback = new AtomicBoolean();
        Runnable confirmStopped = () -> {
            if (stopCallback.get() && sdk.getContainers().isEmpty()) stopped.countDown();
        };
        sdk.setApplicationEventPublisher(event -> {
            if (event instanceof ConcurrentContainerStoppedEvent completed && completed.getSource() == sdk) {
                confirmStopped.run();
            }
        });
        return new BrokerConsumerHandle() {
            private boolean stopRequested;

            @Override public synchronized void startPolling() {
                if (stopRequested) throw new IllegalStateException("MESSAGING_KAFKA_LISTENER_STOP_PENDING");
                sdk.start();
            }
            @Override public boolean isReady() { return sdk.isRunning() && sdk.getAssignedPartitions() != null && !sdk.getAssignedPartitions().isEmpty(); }
            @Override public synchronized void stopPolling() {
                if (stopRequested) return;
                sdk.pause();
                stopRequested = true;
                try {
                    sdk.stop(() -> {
                        stopCallback.set(true);
                        confirmStopped.run();
                    });
                } catch (RuntimeException failure) {
                    if (sdk.isRunning()) stopRequested = false;
                    throw failure;
                }
            }
            @Override public boolean awaitQuiescence(Duration timeout) {
                try { return stopped.await(timeout.toMillis(), TimeUnit.MILLISECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
            }
            @Override public void close() {
                stopPolling();
                // Spring can invoke the stop callback before removing the drained child containers.
                if (stopped.getCount() != 0) {
                    throw new IllegalStateException("MESSAGING_KAFKA_LISTENER_STOP_PENDING");
                }
            }
        };
    }
}
