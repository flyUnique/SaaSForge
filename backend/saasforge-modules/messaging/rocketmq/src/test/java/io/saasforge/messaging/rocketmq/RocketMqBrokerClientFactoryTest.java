package io.saasforge.messaging.rocketmq;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.RocketMqConnectionSettings;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.GlobalEventExecutor;
import org.apache.rocketmq.client.impl.factory.MQClientInstance;
import org.apache.rocketmq.common.ServiceState;
import org.apache.rocketmq.remoting.RPCHook;
import org.apache.rocketmq.remoting.netty.NettyClientConfig;
import org.apache.rocketmq.remoting.netty.NettyRemotingClient;
import org.apache.rocketmq.remoting.protocol.RemotingCommand;
import org.apache.rocketmq.remoting.protocol.RequestCode;
import org.junit.jupiter.api.Test;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RocketMqBrokerClientFactoryTest {
    @org.junit.jupiter.api.Test void publishesTypedCapabilitiesWithoutOpeningAnSdkClient() {
        var capability=new RocketMqBrokerClientFactory().capabilities().orElseThrow();
        org.assertj.core.api.Assertions.assertThat(capability.authenticationModes()).containsExactlyInAnyOrder("NONE","ACL");
        org.assertj.core.api.Assertions.assertThat(capability.tlsSupported()).isEqualTo(false);
    }

    private final RocketMqBrokerClientFactory factory = new RocketMqBrokerClientFactory();
    static ConnectionAccess access(Long id, Long revision, String endpoint) {
        return new ConnectionAccess(id, revision, MetadataOwner.app(11L), new RocketMqConnectionSettings(List.of(endpoint), "senders", false,
                MessagingCredentialKind.NONE, Duration.ofSeconds(3)), BrokerCredentials::none);
    }
    @Test void separateClientGenerationsCannotShareAnSdkClientIdentityEvenOnTheSameHost() {
        var source=access(11L,12L,"broker:9876");
        var first=factory.producer(source);var rebuilt=factory.producer(source);
        var otherProcessEquivalent=new RocketMqBrokerClientFactory().producer(source);
        assertThat(first.buildMQClientId()).isNotEqualTo(rebuilt.buildMQClientId()).isNotEqualTo(otherProcessEquivalent.buildMQClientId());
        assertThat(first.getProducerGroup()).isEqualTo(rebuilt.getProducerGroup()).isEqualTo(otherProcessEquivalent.getProducerGroup());
    }

    @Test void clientInstanceIdentityPreventsNameServerSharingAcrossClustersAndRevisions() {
        var first = factory.producer(access(11L, 12L, "cluster-a:9876"));
        var second = factory.producer(access(21L, 22L, "cluster-b:9876"));
        var rotated = factory.producer(access(11L, 13L, "cluster-a:9876"));
        assertThat(first.getNamesrvAddr()).isEqualTo("cluster-a:9876");
        assertThat(second.getNamesrvAddr()).isEqualTo("cluster-b:9876");
        assertThat(first.buildMQClientId()).isNotEqualTo(second.buildMQClientId()).isNotEqualTo(rotated.buildMQClientId());
        assertThat(first.getProducerGroup()).isEqualTo(rotated.getProducerGroup());
    }
    @Test void supportsOfficialAclHookAndRejectsWrongCredentialKind() {
        var settings = new RocketMqConnectionSettings(List.of("broker:9876"), "senders", false, MessagingCredentialKind.ACCESS_KEY, Duration.ofSeconds(3));
        var acl = new ConnectionAccess(11L, 12L, MetadataOwner.app(11L), settings,
                () -> new BrokerCredentials(MessagingCredentialKind.ACCESS_KEY, "fixture-ak", "fixture-secret"));
        assertThat(factory.aclHook(acl).getClass().getName()).isEqualTo("org.apache.rocketmq.acl.common.AclClientRPCHook");
        assertThatThrownBy(() -> factory.aclHook(new ConnectionAccess(11L, 12L, MetadataOwner.app(11L), settings, BrokerCredentials::none)))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void revokedGenerationDoesNotSignNewPullsAndPreservesAdmittedOffsetCompletion() {
        var acl = org.mockito.Mockito.mock(RPCHook.class);
        var hook = RocketMqBrokerClientFactory.credentialHook(() -> { throw new IllegalStateException("generation revoked"); }, acl, true);
        var pull = RemotingCommand.createRequestCommand(RequestCode.PULL_MESSAGE, null);
        assertThatThrownBy(() -> hook.doBeforeRequest("broker:10911", pull)).hasMessage("generation revoked");
        var heartbeat = RemotingCommand.createRequestCommand(RequestCode.HEART_BEAT, null);
        assertThatThrownBy(() -> hook.doBeforeRequest("broker:10911", heartbeat)).hasMessage("generation revoked");
        org.mockito.Mockito.verifyNoInteractions(acl);
        var offset = RemotingCommand.createRequestCommand(RequestCode.UPDATE_CONSUMER_OFFSET, null);
        hook.doBeforeRequest("broker:10911", offset);
        org.mockito.Mockito.verify(acl).doBeforeRequest("broker:10911", offset);
        var send = RemotingCommand.createRequestCommand(RequestCode.SEND_MESSAGE, null);
        hook.doBeforeRequest("broker:10911", send);
        org.mockito.Mockito.verify(acl).doBeforeRequest("broker:10911", send);
    }

    @Test void swallowedNettyShutdownFailureKeepsTheExactLiveTransportForRetry() throws Exception {
        var shutdownFails = new AtomicBoolean(true);
        var eventLoop = new NioEventLoopGroup(1) {
            @Override public Future<?> shutdownGracefully(long quietPeriod, long timeout, TimeUnit unit) {
                if (shutdownFails.get()) {
                    return GlobalEventExecutor.INSTANCE.newFailedFuture(new IllegalStateException("controlled Netty shutdown failure"));
                }
                return super.shutdownGracefully(quietPeriod, timeout, unit);
            }
        };
        class FaultyTransport extends NettyRemotingClient {
            FaultyTransport() { super(new NettyClientConfig(), null, eventLoop, null); }
            void connect(String address) throws InterruptedException { super.doConnect(address).sync(); }
            @Override public void shutdown() { getCallbackExecutor().shutdown(); }
            void cleanFixture() { super.shutdown(); }
        }
        var transport = new FaultyTransport();
        var instance = org.mockito.Mockito.mock(MQClientInstance.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
        org.mockito.Mockito.when(instance.getClientId()).thenReturn("transport-fixture");
        org.mockito.Mockito.when(instance.getMQClientAPIImpl().getRemotingClient()).thenReturn(transport);
        org.mockito.Mockito.when(instance.getScheduledExecutorService().isShutdown()).thenReturn(true);
        org.mockito.Mockito.when(instance.getPullMessageService().isStopped()).thenReturn(true);
        try (var broker = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            transport.start();
            transport.connect("127.0.0.1:" + broker.getLocalPort());
            try (var peer = broker.accept()) {
                peer.setSoTimeout(2_000);
                assertThatThrownBy(() -> closeNative(instance, transport)).hasMessage("MESSAGING_ROCKETMQ_CLIENT_CLOSE_PENDING");
                assertThat(transport.getCallbackExecutor().isShutdown()).isTrue();
                assertThat(eventLoop.isTerminated()).isFalse();
                shutdownFails.set(false);
                closeNative(instance, transport);
                assertThat(eventLoop.isTerminated()).isTrue();
                assertThat(peer.getInputStream().read()).isEqualTo(-1);
            }
        } finally {
            shutdownFails.set(false);
            transport.cleanFixture();
            eventLoop.shutdownGracefully(0, 2, TimeUnit.SECONDS).sync();
        }
    }

    private static void closeNative(MQClientInstance instance, NettyRemotingClient transport) {
        RocketMqBrokerClientFactory.closeNative(instance, transport::shutdown, () -> ServiceState.SHUTDOWN_ALREADY);
    }

    @Test void refusesTlsRatherThanMutatingProcessGlobalTlsSettings() {
        assertThatThrownBy(() -> factory.validate(new RocketMqConnectionSettings(List.of("broker:9876"), "senders", true,
                MessagingCredentialKind.NONE, Duration.ofSeconds(3))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("TLS");
    }
}
