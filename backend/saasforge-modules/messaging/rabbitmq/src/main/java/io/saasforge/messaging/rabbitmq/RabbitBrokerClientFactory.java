package io.saasforge.messaging.rabbitmq;

import com.rabbitmq.client.Address;
import com.rabbitmq.client.impl.FrameHandler;
import com.rabbitmq.client.impl.FrameHandlerFactory;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerConsumerHandle;
import io.saasforge.messaging.port.BrokerProducerHandle;
import io.saasforge.messaging.port.BrokerProbeHandle;
import io.saasforge.messaging.port.MessageReceiver;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;

import java.io.IOException;
import java.net.Socket;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;

public final class RabbitBrokerClientFactory implements BrokerClientFactory {
    @Override public MessageBrokerType brokerType() { return MessageBrokerType.RABBITMQ; }
    @Override public java.util.Optional<io.saasforge.messaging.core.config.MessagingBrokerCapabilities> capabilities() {
        return java.util.Optional.of(new io.saasforge.messaging.core.config.MessagingBrokerCapabilities(brokerType(),java.util.Set.of(io.saasforge.messaging.core.config.MessagingCredentialKind.USERNAME_PASSWORD),
                java.util.List.of("USERNAME_PASSWORD"),true,"JVM_DEFAULT_TRUST_WITH_HOSTNAME_VERIFICATION"));
    }
    OwnedCachingConnectionFactory connectionFactory(ConnectionAccess access) {
        validate(access.settings());
        return access.withMaterial(credentials -> connectionFactory(access, credentials));
    }

    private OwnedCachingConnectionFactory connectionFactory(ConnectionAccess access, BrokerCredentials credentials) {
        var settings = (RabbitConnectionSettings) access.settings();
        if (credentials.kind() != settings.credentialKind()) throw new IllegalArgumentException("RabbitMQ username/password credentials required");
        // Keep only the generation check in the SDK. Reconnects may outlive the initiating business actor.
        var nativeFactory = new GenerationCheckedFactory(access.checkGeneration());
        nativeFactory.setUsername(credentials.principal()); nativeFactory.setPassword(credentials.secret());
        nativeFactory.setVirtualHost(settings.virtualHost());
        nativeFactory.setConnectionTimeout(Math.toIntExact(settings.timeout().toMillis()));
        nativeFactory.setHandshakeTimeout(Math.toIntExact(settings.timeout().toMillis()));
        nativeFactory.setChannelRpcTimeout(Math.toIntExact(settings.timeout().toMillis()));
        nativeFactory.setAutomaticRecoveryEnabled(false);
        if (settings.tls()) {
            try { nativeFactory.useSslProtocol(SSLContext.getDefault()); nativeFactory.enableHostnameVerification(); }
            catch (Exception unavailable) { throw new IllegalArgumentException("RabbitMQ TLS is unavailable"); }
        }
        var factory = new OwnedCachingConnectionFactory(nativeFactory, settings.timeout());
        factory.setAddresses(String.join(",", settings.endpoints()));
        factory.setConnectionNameStrategy(ignored -> "mq-" + access.connectionId() + "-" + access.revisionId());
        factory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        factory.setPublisherReturns(true);
        return factory;
    }
    @Override public BrokerProbeHandle openProbe(ConnectionAccess access) {
        var factory = connectionFactory(access);
        return new BrokerProbeHandle() {
            @Override public void check() {
                try {
                    if (!factory.createConnection().isOpen()) throw new IllegalStateException("RabbitMQ connection is closed");
                } catch (RuntimeException failure) {
                    throw new IllegalStateException("RabbitMQ vhost handshake failed");
                }
            }
            @Override public void close() { factory.closeOwned(); }
        };
    }

    @Override public BrokerProducerHandle openProducer(ConnectionAccess access) {
        var factory = connectionFactory(access); var template = new RabbitTemplate(factory);
        var sender = new RabbitBrokerMessageSender(template, ((RabbitConnectionSettings) access.settings()).timeout());
        return new BrokerProducerHandle() {
            @Override public void send(io.saasforge.messaging.core.MessageEnvelope envelope, io.saasforge.messaging.core.MessageChannel channel) { sender.send(envelope, channel); }
            @Override public void close() { template.stop(); factory.closeOwned(); }
        };
    }
    @Override public BrokerConsumerHandle openConsumer(ConnectionAccess access, ResolvedSubscription subscription, MessageReceiver receiver) {
        access.requireSubscription(subscription);
        var settings = (RabbitConnectionSettings) access.settings();
        settings.requireSubscriptionVerification();
        var factory = connectionFactory(access);
        var sdk = new SimpleMessageListenerContainer(factory);
        sdk.setQueueNames(subscription.revision().physicalQueue());
        sdk.setConcurrentConsumers(subscription.revision().settings().concurrency());
        sdk.setAutoStartup(false);
        sdk.setAutoDeclare(false);
        sdk.setAmqpAdmin(null);
        sdk.setMissingQueuesFatal(true);
        sdk.setDefaultRequeueRejected(true);
        sdk.setAcknowledgeMode(AcknowledgeMode.AUTO);
        sdk.setForceStop(true);
        sdk.setForceCloseChannel(true);
        sdk.setShutdownTimeout(settings.timeout().toMillis());
        var listener = new RabbitMessageListenerEndpoint(subscription, receiver);
        sdk.setMessageListener(listener::receive);
        return new BrokerConsumerHandle() {
            private final CountDownLatch stopped = new CountDownLatch(1);
            private boolean listenerStarting;
            private boolean stopping;

            @Override public synchronized void startPolling() {
                if (stopping) throw new IllegalStateException("MESSAGING_RABBITMQ_LISTENER_STOP_PENDING");
                // The coordinator owns this handle before any topology HTTP or native handshake can fail.
                new RabbitTopologyVerifier().verify(access, subscription);
                new RabbitTemplate(factory).execute(channel -> {
                    channel.exchangeDeclarePassive(subscription.target().channel().destination().require("exchange"));
                    channel.queueDeclarePassive(subscription.revision().physicalQueue());
                    return null;
                });
                listenerStarting = true;
                sdk.start();
            }

            @Override public boolean isReady() { return sdk.isRunning() && sdk.getActiveConsumerCount() > 0; }

            @Override public synchronized void stopPolling() {
                if (stopping) return;
                stopping = true;
                if (!listenerStarting) {
                    stopped.countDown();
                    return;
                }
                try { sdk.stop(stopped::countDown); }
                catch (RuntimeException failure) { stopping = false; throw failure; }
            }

            @Override public boolean awaitQuiescence(Duration timeout) {
                try { return stopped.await(timeout.toMillis(), TimeUnit.MILLISECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
            }

            @Override public void close() {
                stopPolling();
                factory.closeOwned();
                if (stopped.getCount() != 0 || sdk.getActiveConsumerCount() != 0) {
                    throw new IllegalStateException("MESSAGING_RABBITMQ_LISTENER_STOP_PENDING");
                }
            }
        };
    }

    static final class OwnedCachingConnectionFactory extends CachingConnectionFactory {
        private final GenerationCheckedFactory physical;
        private OwnedCachingConnectionFactory(GenerationCheckedFactory physical, Duration timeout) {
            super(physical);
            this.physical = physical;
            setCloseTimeout(Math.toIntExact(Math.min(timeout.toMillis(), 5_000)));
        }

        void closeOwned() {
            physical.retire();
            boolean interrupted = Thread.interrupted();
            try {
                try { destroy(); }
                finally { physical.finishClosing(); }
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private static final class GenerationCheckedFactory extends com.rabbitmq.client.ConnectionFactory {
        private final Runnable checkGeneration;
        private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
        private boolean retired;

        private GenerationCheckedFactory(Runnable checkGeneration) {
            this.checkGeneration = checkGeneration;
            useBlockingIo();
            var defaults = getSocketConfigurator();
            setSocketConfigurator(socket -> {
                sockets.removeIf(Socket::isClosed);
                sockets.add(socket);
                defaults.configure(socket);
            });
        }

        @Override
        protected synchronized FrameHandlerFactory createFrameHandlerFactory() throws IOException {
            var delegate = super.createFrameHandlerFactory();
            return (address, name) -> openTransport(delegate, address, name);
        }

        private synchronized FrameHandler openTransport(FrameHandlerFactory delegate, Address address, String name) throws IOException {
            if (retired) throw new IllegalStateException("MESSAGING_RABBITMQ_CONNECTION_RETIRED");
            checkGeneration.run();
            return delegate.create(address, name);
        }

        synchronized void retire() { retired = true; }

        void finishClosing() {
            // The SDK can report a shutdown cause before its frame handler closes the socket. Keep the
            // exact transport across failed handshakes and cache reset until the socket itself is closed.
            for (var socket : Set.copyOf(sockets)) {
                try { if (!socket.isClosed()) socket.close(); }
                catch (IOException pending) { /* The same socket is retried by the owning generation. */ }
            }
            sockets.removeIf(Socket::isClosed);
            if (!sockets.isEmpty()) throw new IllegalStateException("MESSAGING_RABBITMQ_CONNECTION_CLOSE_PENDING");
        }
    }
}
