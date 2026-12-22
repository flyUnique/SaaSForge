package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.e2b.E2bControlModels.E2bBoundedSelector;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bCreateCommand;
import io.saasforge.sandbox.e2b.E2bControlModels.State;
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
import java.util.List;
import java.util.Map;
import java.util.Queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class E2bControlPlaneClientTest {

    private static final Instant NOW = Instant.parse("2026-09-11T00:00:00Z");

    @Test
    void createUsesOfficialEndpointAndApiKeyOnlyOnControlRequest() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            server.enqueue(201, fixture("create-201.json"));
            E2bControlPlaneClient client = client(server);

            var session = client.create(new E2bCreateCommand(
                    "template-v1", Duration.ofMinutes(20), Map.of("saasforge.scope", "scope-1"), NOW.plusSeconds(30)));

            CapturedRequest request = server.take();
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.path()).isEqualTo("/sandboxes");
            assertThat(request.headers().getFirst("X-API-Key")).isEqualTo("control-secret");
            assertThat(request.headers().getFirst("Authorization")).isNull();
            assertThat(request.body()).contains("\"templateID\":\"template-v1\"")
                    .contains("\"allow_internet_access\":false")
                    .contains("\"allowPublicTraffic\":false")
                    .contains("\"timeout\":1200")
                    .contains("\"saasforge.scope\":\"scope-1\"");
            assertThat(session.sandboxId()).isEqualTo("sandbox-123");
            assertThat(session.envdAccessToken()).contains("envd-secret");
            assertThat(session.toString()).doesNotContain("envd-secret", "traffic-secret");
        }
    }

    @Test
    void inspectListRenewPauseResumeKillMetricsAndSnapshotUseOfficialRoutes() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            E2bControlPlaneClient client = client(server);
            server.enqueue(200, fixture("inspect-running-200.json"));
            assertThat(client.inspect("sandbox-123", NOW.plusSeconds(30)).state()).isEqualTo(State.RUNNING);
            assertThat(server.take().path()).isEqualTo("/sandboxes/sandbox-123");

            server.enqueue(200, "[" + listedSandbox() + "]");
            assertThat(client.list(
                    new E2bBoundedSelector(Map.of("saasforge.scope", "scope-1"), 10), NOW.plusSeconds(30)))
                    .hasSize(1);
            assertThat(server.take().path()).startsWith("/v2/sandboxes?metadata=");

            server.enqueue(204, "");
            server.enqueue(200, fixture("inspect-running-200.json"));
            client.renew("sandbox-123", NOW.plusSeconds(900), NOW.plusSeconds(30));
            assertThat(server.take().path()).isEqualTo("/sandboxes/sandbox-123/timeout");
            assertThat(server.take().path()).isEqualTo("/sandboxes/sandbox-123");

            server.enqueue(204, "");
            assertThat(client.pause("sandbox-123", NOW.plusSeconds(30)).state()).isEqualTo(State.PAUSED);
            assertThat(server.take().path()).isEqualTo("/sandboxes/sandbox-123/pause");

            server.enqueue(201, fixture("create-201.json"));
            assertThat(client.resume("sandbox-123", NOW.plusSeconds(30)).state()).isEqualTo(State.RUNNING);
            assertThat(server.take().path()).isEqualTo("/sandboxes/sandbox-123/resume");

            server.enqueue(200, "[{\"timestamp\":\"2026-09-11T00:00:00Z\",\"timestampUnix\":1,"
                    + "\"cpuCount\":2,\"cpuUsedPct\":1.5,\"memUsed\":12,\"memTotal\":64,"
                    + "\"diskUsed\":8,\"diskTotal\":128}]");
            assertThat(client.metrics("sandbox-123", NOW.plusSeconds(30)).counters())
                    .containsEntry("diskUsedBytes", 8L);
            assertThat(server.take().path()).startsWith("/sandboxes/sandbox-123/metrics");

            server.enqueue(201, "{\"snapshotID\":\"snapshot-1:default\",\"names\":[\"team/snapshot-1:default\"]}");
            assertThat(client.createSnapshot("sandbox-123", "snapshot-1", NOW.plusSeconds(30)).id())
                    .isEqualTo("snapshot-1:default");
            assertThat(server.take().path()).isEqualTo("/sandboxes/sandbox-123/snapshots");
            server.enqueue(200, "[{\"snapshotID\":\"snapshot-1:default\",\"names\":[\"team/snapshot-1:default\"]}]");
            assertThat(client.findSnapshots("sandbox-123", "snapshot-1", NOW.plusSeconds(30)))
                    .singleElement().satisfies(snapshot -> assertThat(snapshot.id()).isEqualTo("snapshot-1:default"));
            assertThat(server.take().path()).isEqualTo("/snapshots?sandboxID=sandbox-123&name=snapshot-1&limit=2");

            server.enqueue(204, "");
            client.kill("sandbox-123", NOW.plusSeconds(30));
            CapturedRequest kill = server.take();
            assertThat(kill.method()).isEqualTo("DELETE");
            assertThat(kill.path()).isEqualTo("/sandboxes/sandbox-123");
        }
    }

    @Test
    void redirectsAndTransportFailuresAreNeverTreatedAsSuccess() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            server.enqueue(302, "");
            assertThatThrownBy(() -> client(server).inspect("sandbox-123", NOW.plusSeconds(30)))
                    .isInstanceOfSatisfying(E2bControlPlaneException.class, failure -> {
                        assertThat(failure.statusCode()).isEqualTo(302);
                        assertThat(failure.acceptanceUnknown()).isFalse();
                    });
        }
    }

    @Test
    void prematurePeerCloseCannotReplayPreviouslyAuthorizedGet() throws Exception {
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var authorizations = new java.util.concurrent.atomic.AtomicInteger();
        var allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            attempts.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            allowed.set(false);
            exchange.close();
        });
        server.start();
        try {
            var uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            var client = new GeneratedE2bControlPlaneClient(uri, new GeneratedE2bControlPlaneClient.Authorization() {
                @Override
                public <T> T use(Instant deadline, io.saasforge.sandbox.port.SandboxProviderCredentialPort.WireRequest request,
                        java.util.function.Function<String, T> action) {
                    authorizations.incrementAndGet();
                    if (!allowed.get()) throw new SecurityException("fixture revoked");
                    return action.apply("fixture-control-key");
                }
            }, Duration.ofSeconds(3), 1024, Clock.systemUTC());
            assertThatThrownBy(() -> client.inspect("sandbox-123", Instant.now().plusSeconds(3)))
                    .isInstanceOf(E2bControlPlaneException.class);
            assertThat(attempts.get()).isOne();
            assertThat(authorizations.get()).isOne();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void responseBudgetAlsoCoversChunkedResponses() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 0);
            try (var body = exchange.getResponseBody()) {
                body.write(("[ ]" + " ".repeat(256)).getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        try {
            var uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            var client = new GeneratedE2bControlPlaneClient(uri, "fixture-control-key", Duration.ofSeconds(3), 32, Clock.systemUTC());
            assertThatThrownBy(() -> client.list(new E2bBoundedSelector(Map.of("saasforge.scope", "fixture"), 1),
                    Instant.now().plusSeconds(3))).isInstanceOf(E2bControlPlaneException.class);
        } finally {
            server.stop(0);
        }
    }

    private static E2bControlPlaneClient client(FixtureServer server) {
        return new GeneratedE2bControlPlaneClient(
                server.baseUri(), "control-secret", Duration.ofSeconds(5), 1024 * 1024,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static String fixture(String name) throws IOException {
        try (var input = E2bControlPlaneClientTest.class.getResourceAsStream("/e2b/fixtures/control/" + name)) {
            if (input == null) {
                throw new IOException("fixture not found: " + name);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String listedSandbox() {
        return "{\"templateID\":\"template-v1\",\"sandboxID\":\"sandbox-123\","
                + "\"clientID\":\"client-123\",\"startedAt\":\"2026-09-11T00:00:00Z\","
                + "\"endAt\":\"2026-09-12T00:00:00Z\",\"cpuCount\":2,\"memoryMB\":512,"
                + "\"diskSizeMB\":1024,\"metadata\":{\"saasforge.scope\":\"scope-1\"},"
                + "\"state\":\"running\",\"envdVersion\":\"0.1.0\"}";
    }

    private record Response(int status, byte[] body) {
    }

    private record CapturedRequest(String method, String path, com.sun.net.httpserver.Headers headers, String body) {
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

        private synchronized void enqueue(int status, String body) {
            responses.add(new Response(status, body.getBytes(StandardCharsets.UTF_8)));
        }

        private synchronized CapturedRequest take() {
            return requests.remove();
        }

        private synchronized void handle(HttpExchange exchange) throws IOException {
            byte[] requestBody = exchange.getRequestBody().readAllBytes();
            requests.add(new CapturedRequest(
                    exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders(), new String(requestBody, StandardCharsets.UTF_8)));
            Response response = responses.remove();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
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
