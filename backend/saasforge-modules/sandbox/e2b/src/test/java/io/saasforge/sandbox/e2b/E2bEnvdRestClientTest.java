package io.saasforge.sandbox.e2b;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class E2bEnvdRestClientTest {

    private static final Instant NOW = Instant.parse("2026-09-11T00:00:00Z");

    @Test
    void readsAndWritesRawFileBytesOnlyThroughOfficialFilesRoute() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            E2bEnvdRestClient client = client();
            E2bConnectRpcTransport.Endpoint endpoint = endpoint(server);
            server.enqueue(200, "hello".getBytes(StandardCharsets.UTF_8));
            assertThat(client.read(endpoint, "/workspace/a b.txt", NOW.plusSeconds(5)))
                    .isEqualTo("hello".getBytes(StandardCharsets.UTF_8));
            CapturedRequest read = server.take();
            assertThat(read.method()).isEqualTo("GET");
            assertThat(read.path()).isEqualTo("/files?path=%2Fworkspace%2Fa+b.txt");
            assertThat(read.accessToken()).isEqualTo("envd-secret");
            assertThat(read.trafficToken()).isEqualTo("traffic-secret");

            server.enqueue(200, "[]".getBytes(StandardCharsets.UTF_8));
            client.write(endpoint, "/workspace/a b.txt", "world".getBytes(StandardCharsets.UTF_8),
                    NOW.plusSeconds(5));
            CapturedRequest write = server.take();
            assertThat(write.method()).isEqualTo("POST");
            assertThat(write.contentType()).isEqualTo("application/octet-stream");
            assertThat(write.body()).isEqualTo("world".getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test
    void enforcesBodyLimitAndDoesNotFollowRedirects() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            server.enqueue(200, new byte[129]);
            assertThatThrownBy(() -> client().read(endpoint(server), "/workspace/a", NOW.plusSeconds(5)))
                    .isInstanceOf(E2bDataPlaneException.class)
                    .hasMessageContaining("size limit");
            server.take();

            server.enqueue(302, new byte[0]);
            assertThatThrownBy(() -> client().read(endpoint(server), "/workspace/a", NOW.plusSeconds(5)))
                    .isInstanceOfSatisfying(E2bDataPlaneException.class,
                            failure -> assertThat(failure.statusCode()).isEqualTo(302));
        }
    }

    @Test
    void preservesRejectionStatusWhenTheErrorBodyExceedsTheLimit() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(403, 0);
                exchange.getResponseBody().write(new byte[16 * 1024]);
                exchange.getResponseBody().flush();
                release.await(4, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try {
            var endpoint = new E2bConnectRpcTransport.Endpoint(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "sandbox-123", "envd", "traffic");
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                    assertThatThrownBy(() -> client().health(endpoint, NOW.plusSeconds(5)))
                            .isInstanceOfSatisfying(E2bDataPlaneException.class,
                                    failure -> assertThat(failure.statusCode()).isEqualTo(403)));
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    private static E2bEnvdRestClient client() {
        return new GeneratedE2bEnvdRestClient(Duration.ofSeconds(5), 128,
                Clock.fixed(NOW, ZoneOffset.UTC), true);
    }

    private static E2bConnectRpcTransport.Endpoint endpoint(FixtureServer server) {
        return new E2bConnectRpcTransport.Endpoint(
                server.baseUri(), "sandbox-123", "envd-secret", "traffic-secret");
    }

    private record Response(int status, byte[] body) {
    }

    private record CapturedRequest(
            String method,
            String path,
            String contentType,
            String accessToken,
            String trafficToken,
            byte[] body
    ) {
    }

    private static final class FixtureServer implements AutoCloseable {
        private final HttpServer server;
        private final Queue<Response> responses = new ArrayDeque<>();
        private final Queue<CapturedRequest> requests = new ArrayDeque<>();

        private FixtureServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        private URI baseUri() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        }

        private synchronized void enqueue(int status, byte[] body) {
            responses.add(new Response(status, body));
        }

        private synchronized CapturedRequest take() {
            return requests.remove();
        }

        private synchronized void handle(HttpExchange exchange) throws IOException {
            requests.add(new CapturedRequest(
                    exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    exchange.getRequestHeaders().getFirst("X-Access-Token"),
                    exchange.getRequestHeaders().getFirst("E2B-Traffic-Access-Token"),
                    exchange.getRequestBody().readAllBytes()));
            Response response = responses.remove();
            exchange.sendResponseHeaders(response.status(), response.body().length == 0 ? -1 : response.body().length);
            if (response.body().length > 0) {
                exchange.getResponseBody().write(response.body());
            }
            exchange.close();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
