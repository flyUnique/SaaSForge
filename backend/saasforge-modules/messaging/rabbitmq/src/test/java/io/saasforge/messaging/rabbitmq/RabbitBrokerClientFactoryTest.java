package io.saasforge.messaging.rabbitmq;

import com.rabbitmq.client.Address;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.SocketFactory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RabbitBrokerClientFactoryTest {
    @org.junit.jupiter.api.Test void publishesTypedCapabilitiesWithoutOpeningAnSdkClient() {
        var capability=new RabbitBrokerClientFactory().capabilities().orElseThrow();
        org.assertj.core.api.Assertions.assertThat(capability.authenticationModes()).containsExactlyInAnyOrder("USERNAME_PASSWORD");
        org.assertj.core.api.Assertions.assertThat(capability.tlsSupported()).isEqualTo(true);
    }

    private final RabbitBrokerClientFactory factory = new RabbitBrokerClientFactory();
    static ConnectionAccess access(Long id, String host, String user, String password) {
        return new ConnectionAccess(id, id + 1, MetadataOwner.app(11L),
                new RabbitConnectionSettings(List.of(host), "/isolated", false, Duration.ofSeconds(2), "http://localhost:15672"),
                () -> new BrokerCredentials(MessagingCredentialKind.USERNAME_PASSWORD, user, password));
    }
    @Test void createsIndependentFactoriesWithExplicitCredentialsAndReliableConfirms() {
        var first = factory.connectionFactory(access(101L, "cluster-a:5672", "user-a", "secret-a"));
        var second = factory.connectionFactory(access(201L, "cluster-b:5672", "user-b", "secret-b"));
        try {
            assertThat(first.getRabbitConnectionFactory()).isNotSameAs(second.getRabbitConnectionFactory());
            assertThat(first.getRabbitConnectionFactory().getUsername()).isEqualTo("user-a");
            assertThat(second.getRabbitConnectionFactory().getUsername()).isEqualTo("user-b");
            assertThat(first.getRabbitConnectionFactory().getVirtualHost()).isEqualTo("/isolated");
            assertThat(first.isPublisherConfirms()).isTrue(); assertThat(first.isPublisherReturns()).isTrue();
        } finally { first.destroy(); second.destroy(); }
    }
    @Test void rechecksGenerationBeforeOpeningEveryPhysicalConnection() throws Exception {
        try (var listener = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            listener.setSoTimeout(150);
            var local = access(101L, "127.0.0.1:" + listener.getLocalPort(), "user-a", "secret-a");
            var checks = new java.util.concurrent.atomic.AtomicInteger();
            var guarded = new ConnectionAccess(local.key(), local.settings(), local.lease(), () -> {
                checks.incrementAndGet();
                throw new IllegalStateException("generation revoked");
            });
            var caching = factory.connectionFactory(guarded);
            try {
                for (int attempt = 0; attempt < 2; attempt++) {
                    assertThatThrownBy(caching::createConnection).hasMessage("generation revoked");
                }
                assertThat(checks.get()).isEqualTo(2);
                assertThatThrownBy(listener::accept).isInstanceOf(java.net.SocketTimeoutException.class);
            } finally {
                caching.destroy();
            }
        }
    }

    @Test void endpointFailoverRechecksGenerationBeforeTheSecondSocket() throws Exception {
        try (var first = loopback(); var second = loopback(); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var local = access(101L, endpoint(first), "user", "password");
            var revoked = new AtomicBoolean();
            var guarded = new ConnectionAccess(local.key(), local.settings(), local.lease(), () -> {
                if (revoked.get()) throw new IllegalStateException("generation revoked");
            });
            var caching = factory.connectionFactory(guarded);
            try {
                var nativeFactory = caching.getRabbitConnectionFactory();
                var addresses = List.of(Address.parseAddress(endpoint(first)), Address.parseAddress(endpoint(second)));
                var connecting = workers.submit(() -> nativeFactory.newConnection(() -> addresses));
                try (var accepted = first.accept()) {
                    assertThat(accepted.getInputStream().read()).isEqualTo((int) 'A');
                    revoked.set(true);
                }
                assertThatThrownBy(() -> connecting.get(4, TimeUnit.SECONDS)).hasRootCauseMessage("generation revoked");
                second.setSoTimeout(250);
                assertThatThrownBy(second::accept).isInstanceOf(SocketTimeoutException.class);

                revoked.set(false);
                second.setSoTimeout(2_000);
                var healthy = workers.submit(() -> nativeFactory.newConnection(() -> addresses));
                try (var ignored = first.accept()) { }
                try (var ignored = second.accept()) { }
                assertThatThrownBy(() -> healthy.get(4, TimeUnit.SECONDS)).hasCauseInstanceOf(IOException.class);
            } finally { caching.closeOwned(); }
        }
    }

    @Test void failedHandshakeKeepsThePhysicalSocketUntilItsCloseCompletes() throws Exception {
        try (var server = loopback(); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var permitPhysicalClose = new AtomicBoolean();
            var socket = new Socket() {
                @Override public synchronized void close() throws IOException {
                    if (!permitPhysicalClose.get()) throw new IOException("controlled physical close failure");
                    super.close();
                }
            };
            var caching = factory.connectionFactory(access(101L, endpoint(server), "user", "password"));
            var nativeSockets = org.mockito.Mockito.mock(SocketFactory.class);
            org.mockito.Mockito.when(nativeSockets.createSocket()).thenReturn(socket);
            caching.getRabbitConnectionFactory().setSocketFactory(nativeSockets);
            try {
                var starting = workers.submit(caching::createConnection);
                try (var peer = server.accept()) {
                    assertThat(peer.getInputStream().read()).isEqualTo((int) 'A');
                }
                assertThatThrownBy(() -> starting.get(5, TimeUnit.SECONDS)).isInstanceOf(java.util.concurrent.ExecutionException.class);
                assertThat(socket.isClosed()).isFalse();
                assertThatThrownBy(caching::closeOwned).hasMessage("MESSAGING_RABBITMQ_CONNECTION_CLOSE_PENDING");
                assertThat(socket.isClosed()).isFalse();
                permitPhysicalClose.set(true);
                caching.closeOwned();
                assertThat(socket.isClosed()).isTrue();
            } finally {
                permitPhysicalClose.set(true);
                socket.close();
            }
        }
    }

    private static ServerSocket loopback() throws IOException {
        var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        socket.setSoTimeout(3_000);
        return socket;
    }

    private static String endpoint(ServerSocket socket) {
        return "127.0.0.1:" + socket.getLocalPort();
    }

    @Test void rejectsAbsentCredentialsAndUnsafeManagementUris() {
        var settings = new RabbitConnectionSettings(List.of("broker:5672"), "/", false, Duration.ofSeconds(2));
        assertThatThrownBy(() -> factory.connectionFactory(new ConnectionAccess(101L, 102L, MetadataOwner.app(11L), settings, BrokerCredentials::none)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RabbitConnectionSettings(List.of("broker:5672"), "/", false, Duration.ofSeconds(2), "http://user:password@broker:15672"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
