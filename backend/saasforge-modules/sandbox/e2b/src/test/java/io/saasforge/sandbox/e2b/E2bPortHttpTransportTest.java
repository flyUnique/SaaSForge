package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.provider.SandboxPortHttpRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortLeaseReference;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class E2bPortHttpTransportTest {
    @Test
    void privateTrafficUsesOnlyServerTokenAndFiltersResponseHeaders() throws Exception {
        AtomicReference<com.sun.net.httpserver.Headers> headers = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", exchange -> {
            headers.set(exchange.getRequestHeaders());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.getResponseHeaders().add("Set-Cookie", "never-copy=secret");
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });
        server.start();
        try {
            var request = request("POST", "hello".getBytes(StandardCharsets.UTF_8), 64);
            var response = transport().request(uri(server, "/echo"), "sandbox-1", 8080, "server-traffic-secret",
                    request, Instant.now().plusSeconds(2));
            assertThat(response.body()).isEqualTo("ok".getBytes(StandardCharsets.UTF_8));
            assertThat(response.headers()).containsOnlyKeys("content-type");
            assertThat(headers.get().getFirst("e2b-traffic-access-token")).isEqualTo("server-traffic-secret");
            assertThat(headers.get().getFirst("Authorization")).isNull();
            assertThat(headers.get().getFirst("Cookie")).isNull();
            assertThat(headers.get().getFirst("X-Access-Token")).isNull();
            assertThat(body.get()).isEqualTo("hello");
        } finally { server.stop(0); }
    }

    @Test
    void redirectIsNotFollowedAndResponseIsBoundedDuringConsumption() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/redirect", exchange -> {
            hits.incrementAndGet();
            exchange.getResponseHeaders().add("Location", "/secret");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/secret", exchange -> { hits.incrementAndGet(); exchange.close(); });
        server.createContext("/large", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(new byte[1024]);
            exchange.close();
        });
        server.start();
        try {
            assertThatThrownBy(() -> transport().request(uri(server, "/redirect"), "sandbox-1", 8080,
                    "traffic", request("GET", new byte[0], 64), Instant.now().plusSeconds(2)))
                    .isInstanceOf(E2bDataPlaneException.class).hasMessageContaining("redirect");
            assertThat(hits).hasValue(1);
            assertThatThrownBy(() -> transport().request(uri(server, "/large"), "sandbox-1", 8080,
                    "traffic", request("GET", new byte[0], 64), Instant.now().plusSeconds(2)))
                    .isInstanceOf(E2bDataPlaneException.class).hasMessageContaining("limit");
        } finally { server.stop(0); }
    }

    @Test
    void sandboxAndPortCannotBeOverridden() {
        assertThatThrownBy(() -> transport().request(URI.create("https://8080-other.e2b.dev/"),
                "sandbox-1", 8080, "traffic", request("GET", new byte[0], 64), Instant.now().plusSeconds(2)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> transport().request(URI.create("https://9090-sandbox-1.e2b.dev/"),
                "sandbox-1", 8080, "traffic", request("GET", new byte[0], 64), Instant.now().plusSeconds(2)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static E2bPortHttpTransport transport() {
        return new E2bPortHttpTransport(Duration.ofSeconds(2), Clock.systemUTC(), true);
    }

    private static SandboxPortHttpRequest request(String method, byte[] body, int maximum) {
        return new SandboxPortHttpRequest(new SandboxPortLeaseReference("lease-1"), method, "/echo",
                Map.of("content-type", "text/plain"), body, maximum);
    }

    private static URI uri(HttpServer server, String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }
}
