package io.saasforge.messaging.rocketmq;

import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.RocketMqConnectionSettings;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerConsumerHandle;
import io.saasforge.messaging.port.BrokerProducerHandle;
import io.saasforge.messaging.port.BrokerProbeHandle;
import io.saasforge.messaging.port.MessageReceiver;
import io.netty.channel.EventLoopGroup;
import org.apache.rocketmq.acl.common.AclClientRPCHook;
import org.apache.rocketmq.acl.common.SessionCredentials;
import org.apache.rocketmq.client.ClientConfig;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.impl.MQClientManager;
import org.apache.rocketmq.client.impl.factory.MQClientInstance;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.ServiceState;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.remoting.RPCHook;
import org.apache.rocketmq.remoting.netty.NettyRemotingClient;
import org.apache.rocketmq.remoting.protocol.RemotingCommand;
import org.apache.rocketmq.remoting.protocol.RequestCode;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class RocketMqBrokerClientFactory implements BrokerClientFactory {
    private static final Field TRANSPORT_WORKER = transportWorker();
    private static final long CLOSE_WAIT_SECONDS = 5;
    @Override public MessageBrokerType brokerType() { return MessageBrokerType.ROCKETMQ; }
    @Override public java.util.Optional<io.saasforge.messaging.core.config.MessagingBrokerCapabilities> capabilities() {
        return java.util.Optional.of(new io.saasforge.messaging.core.config.MessagingBrokerCapabilities(brokerType(),java.util.Set.of(io.saasforge.messaging.core.config.MessagingCredentialKind.NONE,io.saasforge.messaging.core.config.MessagingCredentialKind.ACCESS_KEY),
                java.util.List.of("NONE","ACL"),false,"UNSUPPORTED_PER_CONNECTION"));
    }
    @Override public void validate(BrokerConnectionSettings settings) {
        BrokerClientFactory.super.validate(settings);
        // This SDK's TLS trust configuration is process-global. It cannot isolate per-connection trust.
        if (((RocketMqConnectionSettings) settings).tls()) throw new IllegalArgumentException("RocketMQ per-connection TLS is unavailable");
    }
    RPCHook aclHook(ConnectionAccess access) {
        validate(access.settings());
        return access.withMaterial(credentials -> {
            if (credentials.kind() != access.settings().credentialKind()) throw new IllegalArgumentException("RocketMQ credential kind mismatch");
            return credentials.kind() == MessagingCredentialKind.NONE ? null
                    : new AclClientRPCHook(new SessionCredentials(credentials.principal(), credentials.secret()));
        });
    }
    private void configure(ClientConfig sdk, ConnectionAccess access, String role) {
        var settings = (RocketMqConnectionSettings) access.settings();
        sdk.setNamesrvAddr(String.join(";", settings.endpoints()));
        sdk.setInstanceName("mq-" + access.connectionId() + "-" + access.revisionId() + "-" + role + "-" + java.util.UUID.randomUUID());
        sdk.setUseTLS(false);
        sdk.setMqClientApiTimeout(Math.toIntExact(settings.timeout().toMillis()));
    }
    DefaultMQProducer producer(ConnectionAccess access) {
        var settings = (RocketMqConnectionSettings) access.settings();
        var sdk = new DefaultMQProducer(settings.producerGroup(), credentialHook(access.checkGeneration(), aclHook(access), false));
        configure(sdk, access, "producer");
        sdk.setSendMsgTimeout(Math.toIntExact(settings.timeout().toMillis()));
        return sdk;
    }
    @Override public BrokerProbeHandle openProbe(ConnectionAccess access) {
        var sdk = producer(access);
        return new BrokerProbeHandle() {
            @Override public void check() {
                try {
                    sdk.start();
                    sdk.getDefaultMQProducerImpl().getMqClientFactory().getMQClientAPIImpl()
                            .getBrokerClusterInfo(access.settings().timeout().toMillis());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("RocketMQ NameServer metadata probe interrupted");
                } catch (Exception failure) {
                    throw new IllegalStateException("RocketMQ NameServer metadata probe failed");
                }
            }
            @Override public void close() { closeProducer(sdk); }
        };
    }

    @Override public BrokerProducerHandle openProducer(ConnectionAccess access) {
        var sdk = producer(access);
        var handle = producerHandle(access, sdk);
        try { startProducer(sdk); }
        catch (RuntimeException failure) { handle.close(); throw failure; }
        return handle;
    }

    @Override public void openProducer(ConnectionAccess access, Consumer<BrokerProducerHandle> own) {
        var sdk = producer(access);
        own.accept(producerHandle(access, sdk));
        startProducer(sdk);
    }

    private static void startProducer(DefaultMQProducer sdk) {
        try { sdk.start(); }
        catch (Exception failure) { throw new IllegalStateException("RocketMQ producer startup failed"); }
    }

    private static BrokerProducerHandle producerHandle(ConnectionAccess access, DefaultMQProducer sdk) {
        var sender = new RocketMqBrokerMessageSender(sdk, ((RocketMqConnectionSettings) access.settings()).timeout().toMillis());
        return new BrokerProducerHandle() {
            @Override public void send(io.saasforge.messaging.core.MessageEnvelope envelope, io.saasforge.messaging.core.MessageChannel channel) { sender.send(envelope, channel); }
            @Override public void close() { closeProducer(sdk); }
        };
    }
    DefaultMQPushConsumer consumer(ConnectionAccess access, ResolvedSubscription subscription) {
        access.requireSubscription(subscription);
        var sdk = new DefaultMQPushConsumer(subscription.revision().physicalGroup(), credentialHook(access.checkGeneration(), aclHook(access), true));
        configure(sdk, access, "consumer-" + subscription.root().id());
        sdk.setConsumeFromWhere(subscription.revision().settings().initialPosition() == MessagingInitialPosition.EARLIEST
                ? ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET : ConsumeFromWhere.CONSUME_FROM_LAST_OFFSET);
        sdk.setConsumeThreadMin(subscription.revision().settings().concurrency());
        sdk.setConsumeThreadMax(subscription.revision().settings().concurrency());
        sdk.setConsumeMessageBatchMaxSize(1);
        sdk.setMaxReconsumeTimes(Integer.MAX_VALUE);
        return sdk;
    }
    static RPCHook credentialHook(Runnable checkGeneration, RPCHook acl, boolean subscriber) {
        return new RPCHook() {
            @Override public void doBeforeRequest(String remoteAddress, RemotingCommand request) {
                // The remoting client obtains its TCP channel first. Stop new Broker heartbeats and
                // fetches here while preserving admitted sends, offset updates and unregister.
                int code = request.getCode();
                if (code == RequestCode.HEART_BEAT || subscriber
                        && (code == RequestCode.PULL_MESSAGE || code == RequestCode.LITE_PULL_MESSAGE || code == RequestCode.POP_MESSAGE)) {
                    checkGeneration.run();
                }
                if (acl != null) acl.doBeforeRequest(remoteAddress, request);
            }

            @Override public void doAfterResponse(String remoteAddress, RemotingCommand request, RemotingCommand response) {
                if (acl != null) acl.doAfterResponse(remoteAddress, request, response);
            }
        };
    }

    private static void closeProducer(DefaultMQProducer sdk) {
        var producer = sdk.getDefaultMQProducerImpl();
        closeNative(producer.getMqClientFactory(), sdk::shutdown, producer::getServiceState);
    }

    static void closeNative(MQClientInstance instance, Runnable shutdown, Supplier<ServiceState> state) {
        boolean interrupted = Thread.interrupted();
        try {
            shutdown.run();
            if (state.get() == ServiceState.RUNNING) throw closePending();
            if (instance == null) return;
            // The SDK's outer shutdown can skip a client allocated by a failed start.
            if (!instance.getPullMessageService().isStopped()) instance.getPullMessageService().shutdown(true);
            if (!instance.getScheduledExecutorService().isShutdown()) instance.getScheduledExecutorService().shutdownNow();
            if (!(instance.getMQClientAPIImpl().getRemotingClient() instanceof NettyRemotingClient netty)) throw closePending();
            var worker = workerOf(netty);
            if (!worker.isShuttingDown() || !netty.getCallbackExecutor().isShutdown()) netty.shutdown();
            if (!worker.isTerminated()) {
                var terminated = worker.shutdownGracefully(0, CLOSE_WAIT_SECONDS, TimeUnit.SECONDS);
                if (!terminated.awaitUninterruptibly(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)
                        || !terminated.isSuccess() || !worker.isTerminated()) throw closePending();
            }
            if (!netty.getCallbackExecutor().isShutdown()) throw closePending();
            MQClientManager.getInstance().getFactoryTable().remove(instance.getClientId(), instance);
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static Field transportWorker() {
        // RocketMQ 5.3.3 constructs this remoting client internally and exposes no transport termination accessor.
        // The Netty worker owns the SocketChannels, while the public callback executor has an independent lifecycle.
        try {
            var field = NettyRemotingClient.class.getDeclaredField("eventLoopGroupWorker");
            if (field.getType() == EventLoopGroup.class && field.trySetAccessible()) return field;
        } catch (NoSuchFieldException unavailable) {
            throw new IllegalStateException("RocketMQ transport lifecycle unavailable", unavailable);
        }
        throw new IllegalStateException("RocketMQ transport lifecycle unavailable");
    }

    private static EventLoopGroup workerOf(NettyRemotingClient transport) {
        try { return (EventLoopGroup) TRANSPORT_WORKER.get(transport); }
        catch (IllegalAccessException unavailable) { throw closePending(); }
    }

    private static IllegalStateException closePending() {
        return new IllegalStateException("MESSAGING_ROCKETMQ_CLIENT_CLOSE_PENDING");
    }

    @Override public BrokerConsumerHandle openConsumer(ConnectionAccess access, ResolvedSubscription subscription, MessageReceiver receiver) {
        var sdk = consumer(access, subscription);
        var handle = new ConsumerHandle(sdk, ((RocketMqConnectionSettings) access.settings()).timeout());
        var endpoint = new RocketMqMessageListenerEndpoint(subscription, receiver);
        try { sdk.subscribe(subscription.target().channel().destination().require("topic"), subscription.target().channel().destination().require("tag")); }
        catch (Exception failure) { sdk.shutdown(); throw new IllegalArgumentException("RocketMQ subscription rejected"); }
        sdk.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            synchronized (handle) { if (!handle.polling) return ConsumeConcurrentlyStatus.RECONSUME_LATER; handle.inFlight++; }
            try {
                for (var message : messages) endpoint.receive(message);
                return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
            } catch (RuntimeException failure) {
                return ConsumeConcurrentlyStatus.RECONSUME_LATER;
            } finally { synchronized (handle) { handle.inFlight--; handle.notifyAll(); } }
        });
        return handle;
    }
    private static final class ConsumerHandle implements BrokerConsumerHandle {
        private final DefaultMQPushConsumer sdk;
        private final Duration timeout;
        private boolean polling;
        private int inFlight;
        ConsumerHandle(DefaultMQPushConsumer sdk, Duration timeout) { this.sdk = sdk; this.timeout = timeout; }
        @Override public void startPolling() {
            synchronized (this) { polling = true; }
            try { sdk.start(); }
            catch (Exception failure) { stopPolling(); sdk.shutdown(); throw new IllegalStateException("RocketMQ consumer startup failed"); }
        }
        @Override public boolean isReady() {
            return sdk.getDefaultMQPushConsumerImpl().getServiceState() == org.apache.rocketmq.common.ServiceState.RUNNING
                    && !sdk.getDefaultMQPushConsumerImpl().getRebalanceImpl().getProcessQueueTable().isEmpty();
        }
        @Override public void stopPolling() { synchronized (this) { polling = false; } sdk.suspend(); }
        @Override public synchronized boolean awaitQuiescence(Duration budget) {
            long deadline = System.nanoTime() + budget.toNanos();
            while (inFlight > 0) {
                long left = deadline - System.nanoTime(); if (left <= 0) return false;
                try { TimeUnit.NANOSECONDS.timedWait(this, left); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
            }
            return true;
        }
        @Override public void close() {
            stopPolling();
            var consumer = sdk.getDefaultMQPushConsumerImpl();
            closeNative(consumer.getmQClientFactory(), () -> consumer.shutdown(timeout.toMillis()), consumer::getServiceState);
        }
    }
}
