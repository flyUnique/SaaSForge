package io.saasforge.sandbox.opensandbox;

import com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxReadyTimeoutException;
import com.alibaba.opensandbox.sandbox.domain.exceptions.SnapshotFailedException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OpenSandboxPinnedControlPlaneTest {
    @Test
    void terminalFailedSnapshotCannotBeReturnedAsReady() throws Exception {
        var polls = new AtomicInteger();
        var server = snapshotServer("Failed", polls::incrementAndGet);
        try (var gateway = new OpenSandboxPinnedControlPlane(
                endpoint(server), Clock.systemUTC(), Instant.now().plusSeconds(4), true,
                (wire, action) -> action.apply(null))) {
            assertThatThrownBy(() -> gateway.createSnapshot("os-1", "snap"))
                    .isInstanceOf(SnapshotFailedException.class).hasMessage("OpenSandbox snapshot failed");
            assertThat(polls.get()).isOne();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void readyResponseReceivedAfterDeadlineRemainsUnconfirmed() throws Exception {
        Instant now = Instant.parse("2026-11-10T00:00:00Z");
        var time = new AtomicReference<>(now);
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> time.get());
        var server = snapshotServer("Ready", () -> time.set(now.plusSeconds(5)));
        try (var gateway = new OpenSandboxPinnedControlPlane(
                endpoint(server), clock, now.plusSeconds(4), true, (wire, action) -> action.apply(null))) {
            assertThatThrownBy(() -> gateway.createSnapshot("os-1", "snap"))
                    .isInstanceOf(SandboxReadyTimeoutException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void httpsNoneIgnoresAmbientProxyAndRejectsNonLoopbackDnsForOriginalHostname() throws Exception {
        var dnsHost = new AtomicReference<String>();
        var proxyLookups = new AtomicInteger();
        var proxySelector = new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                proxyLookups.incrementAndGet();
                return List.of(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 1)));
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, java.io.IOException failure) {
                throw new AssertionError("Unexpected attempt to use the ambient proxy");
            }
        };
        InetAddress nonLoopback = InetAddress.getByAddress(new byte[]{(byte) 192, 0, 2, 1});
        try (var gateway = new OpenSandboxPinnedControlPlane(
                URI.create("https://localhost:9443/tenant:ops/v1"), Clock.systemUTC(),
                Instant.now().plusSeconds(3), true, host -> {
                    dnsHost.set(host);
                    return List.of(nonLoopback);
                }, proxySelector, (wire, action) -> action.apply(null))) {
            assertThatThrownBy(() -> gateway.list(Map.of("fixture", "none")))
                    .hasRootCauseInstanceOf(UnknownHostException.class);
            assertThat(dnsHost.get()).isEqualTo("localhost");
            assertThat(proxyLookups.get()).isZero();
        }
    }

    private static HttpServer snapshotServer(String result, Runnable onPoll) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean polling = exchange.getRequestMethod().equals("GET");
            if (polling) onPoll.run();
            var body = """
                    {"id":"snap-1","sandboxId":"os-1","status":{"state":"%s","message":"fixture-private"},
                     "createdAt":"2026-09-01T00:00:00Z","name":"snap"}
                    """.formatted(polling ? result : "Creating").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        return server;
    }

    private static URI endpoint(HttpServer server) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
    }
}
