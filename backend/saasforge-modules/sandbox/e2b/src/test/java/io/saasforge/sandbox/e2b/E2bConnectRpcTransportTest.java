package io.saasforge.sandbox.e2b;

import com.google.protobuf.MessageLite;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import process.ProcessOuterClass;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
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

class E2bConnectRpcTransportTest {

    private static final Instant NOW = Instant.parse("2026-09-11T00:00:00Z");

    @Test
    void streamDeadlineAlsoBoundsBodyReadsAfterHeadersArrive() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().flush();
            try { release.await(3, TimeUnit.SECONDS); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
            exchange.close();
        });
        server.start();
        try {
            var endpoint = new E2bConnectRpcTransport.Endpoint(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "sandbox-123", "envd", "traffic");
            var transport = new E2bConnectRpcTransport(Duration.ofSeconds(5), 1024, Clock.systemUTC(), true);
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(1), () ->
                    assertThatThrownBy(() -> transport.serverStreamingUntil(endpoint, "process.Process", "Start",
                            ProcessOuterClass.StartRequest.getDefaultInstance(), ProcessOuterClass.StartResponse.parser(),
                            Instant.now().plusMillis(150), response -> false))
                            .isInstanceOf(E2bDataPlaneException.class).hasMessageContaining("deadline"));
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    void outputPollingReturnsCompleteFramesWhenBodyIsStillOpenAtDeadline() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        var output = ProcessOuterClass.ConnectResponse.newBuilder().setEvent(
                ProcessOuterClass.ProcessEvent.newBuilder().setData(ProcessOuterClass.ProcessEvent.DataEvent.newBuilder()
                        .setStdout(com.google.protobuf.ByteString.copyFromUtf8("partial")))).build();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(frames(output));
            exchange.getResponseBody().flush();
            try { release.await(3, TimeUnit.SECONDS); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
            exchange.close();
        });
        server.start();
        try {
            var endpoint = new E2bConnectRpcTransport.Endpoint(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "sandbox-123", "envd", "traffic");
            var transport = new E2bConnectRpcTransport(Duration.ofSeconds(5), 1024, Clock.systemUTC(), true);
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(1), () ->
                    assertThat(transport.pollStream(endpoint, "process.Process", "Connect",
                            ProcessOuterClass.ConnectRequest.getDefaultInstance(), ProcessOuterClass.ConnectResponse.parser(),
                            Instant.now().plusMillis(150), response -> response.getEvent().hasEnd())).containsExactly(output));
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    void unaryUsesOfficialConnectEnvelopeAndSandboxBoundHeaders() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            server.enqueue(200, frames(ProcessOuterClass.UpdateResponse.getDefaultInstance(), endStream("{}")));
            E2bConnectRpcTransport transport = transport(1024);
            var endpoint = endpoint(server);

            ProcessOuterClass.UpdateRequest request = ProcessOuterClass.UpdateRequest.newBuilder()
                    .setProcess(ProcessOuterClass.ProcessSelector.newBuilder().setPid(17))
                    .build();
            transport.unary(endpoint, "process.Process", "Update", request,
                    ProcessOuterClass.UpdateResponse.parser(), NOW.plusSeconds(5));

            CapturedRequest captured = server.take();
            assertThat(captured.path()).isEqualTo("/process.Process/Update");
            assertThat(captured.contentType()).isEqualTo("application/connect+proto");
            assertThat(captured.accessToken()).isEqualTo("envd-secret");
            assertThat(captured.trafficToken()).isEqualTo("traffic-secret");
            assertThat(captured.sandboxId()).isEqualTo("sandbox-123");
            assertThat(captured.sandboxPort()).isEqualTo("49983");
            assertThat(captured.authorization()).isEqualTo("Basic dXNlcjo=");
            assertThat(parseFirst(captured.body(), ProcessOuterClass.UpdateRequest.parser())).isEqualTo(request);
        }
    }

    @Test
    void onlyTrustedRootEndpointSelectsTheSupervisorAccount() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            server.enqueue(200, frames(ProcessOuterClass.UpdateResponse.getDefaultInstance(), endStream("{}")));
            transport(1024).unary(endpoint(server).asRoot(), "process.Process", "Update",
                    ProcessOuterClass.UpdateRequest.getDefaultInstance(), ProcessOuterClass.UpdateResponse.parser(), NOW.plusSeconds(5));
            assertThat(server.take().authorization()).isEqualTo("Basic cm9vdDo=");
        }
    }

    @Test
    void serverFailureAfterDispatchDoesNotProveThatMutationWasNotAccepted() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            server.enqueue(500, new byte[0]);
            assertThatThrownBy(() -> transport(1024).unary(endpoint(server), "process.Process", "SendInput",
                    ProcessOuterClass.SendInputRequest.getDefaultInstance(), ProcessOuterClass.SendInputResponse.parser(), NOW.plusSeconds(5)))
                    .isInstanceOfSatisfying(E2bDataPlaneException.class, failure -> assertThat(failure.acceptanceUnknown()).isTrue());
        }
    }

    @Test
    void rejectsAnOversizedUnaryResponseBeforeTheServerClosesTheBody() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(500, 0);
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
                    assertThatThrownBy(() -> transport(128).unary(endpoint, "process.Process", "SendInput",
                            ProcessOuterClass.SendInputRequest.getDefaultInstance(),
                            ProcessOuterClass.SendInputResponse.parser(), NOW.plusSeconds(5)))
                            .isInstanceOfSatisfying(E2bDataPlaneException.class, failure -> {
                                assertThat(failure.statusCode()).isEqualTo(500);
                                assertThat(failure.acceptanceUnknown()).isTrue();
                            }));
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    void streamingPreservesFramesAndRejectsConnectErrors() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            ProcessOuterClass.StartResponse first = ProcessOuterClass.StartResponse.newBuilder()
                    .setEvent(ProcessOuterClass.ProcessEvent.newBuilder()
                            .setStart(ProcessOuterClass.ProcessEvent.StartEvent.newBuilder().setPid(42)))
                    .build();
            ProcessOuterClass.StartResponse second = ProcessOuterClass.StartResponse.newBuilder()
                    .setEvent(ProcessOuterClass.ProcessEvent.newBuilder()
                            .setData(ProcessOuterClass.ProcessEvent.DataEvent.newBuilder()
                                    .setStdout(com.google.protobuf.ByteString.copyFromUtf8("ready\n"))))
                    .build();
            server.enqueue(200, frames(first, second, endStream("{}")));

            var events = transport(1024).serverStreaming(endpoint(server), "process.Process", "Start",
                    ProcessOuterClass.StartRequest.getDefaultInstance(), ProcessOuterClass.StartResponse.parser(),
                    NOW.plusSeconds(5));

            assertThat(events).containsExactly(first, second);
            server.take();

            server.enqueue(200, frames(endStream("{\"error\":{\"code\":\"permission_denied\","
                    + "\"message\":\"do not expose upstream detail\"}}")));
            assertThatThrownBy(() -> transport(1024).unary(endpoint(server), "process.Process", "Update",
                    ProcessOuterClass.UpdateRequest.getDefaultInstance(),
                    ProcessOuterClass.UpdateResponse.parser(), NOW.plusSeconds(5)))
                    .isInstanceOfSatisfying(E2bDataPlaneException.class, failure -> {
                        assertThat(failure.safeCode()).isEqualTo("permission_denied");
                        assertThat(failure.getMessage()).doesNotContain("upstream detail");
                    });
        }
    }

    @Test
    void streamingUntilReturnsOnStartWithoutWaitingForEndStream() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            ProcessOuterClass.StartResponse started = ProcessOuterClass.StartResponse.newBuilder()
                    .setEvent(ProcessOuterClass.ProcessEvent.newBuilder()
                            .setStart(ProcessOuterClass.ProcessEvent.StartEvent.newBuilder().setPid(42)))
                    .build();
            server.enqueue(200, frames(started));

            var events = transport(1024).serverStreamingUntil(
                    endpoint(server), "process.Process", "Start",
                    ProcessOuterClass.StartRequest.getDefaultInstance(), ProcessOuterClass.StartResponse.parser(),
                    NOW.plusSeconds(5), response -> response.getEvent().hasStart());

            assertThat(events).containsExactly(started);
            server.take();
        }
    }

    @Test
    void clientStreamingSendsOrderedConnectFrames() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            server.enqueue(200, frames(ProcessOuterClass.StreamInputResponse.getDefaultInstance(), endStream("{}")));
            ProcessOuterClass.StreamInputRequest start = ProcessOuterClass.StreamInputRequest.newBuilder()
                    .setStart(ProcessOuterClass.StreamInputRequest.StartEvent.newBuilder()
                            .setProcess(ProcessOuterClass.ProcessSelector.newBuilder().setPid(17)))
                    .build();
            ProcessOuterClass.StreamInputRequest data = ProcessOuterClass.StreamInputRequest.newBuilder()
                    .setData(ProcessOuterClass.StreamInputRequest.DataEvent.newBuilder()
                            .setInput(ProcessOuterClass.ProcessInput.newBuilder()
                                    .setStdin(com.google.protobuf.ByteString.copyFromUtf8("one"))))
                    .build();

            transport(1024).clientStreaming(endpoint(server), "process.Process", "StreamInput",
                    java.util.List.of(start, data), ProcessOuterClass.StreamInputResponse.parser(),
                    NOW.plusSeconds(5));

            assertThat(parseMessages(server.take().body(), ProcessOuterClass.StreamInputRequest.parser()))
                    .containsExactly(start, data);
        }
    }

    @Test
    void rejectsOversizedTruncatedCompressedAndExpiredMessages() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            server.enqueue(200, ByteBuffer.allocate(5).put((byte) 0).putInt(4096).array());
            assertThatThrownBy(() -> transport(128).unary(endpoint(server), "process.Process", "Update",
                    ProcessOuterClass.UpdateRequest.getDefaultInstance(),
                    ProcessOuterClass.UpdateResponse.parser(), NOW.plusSeconds(5)))
                    .isInstanceOf(E2bDataPlaneException.class)
                    .hasMessageContaining("size limit");
            server.take();

            server.enqueue(200, new byte[]{0, 0, 0, 0, 3, 1});
            assertThatThrownBy(() -> transport(128).unary(endpoint(server), "process.Process", "Update",
                    ProcessOuterClass.UpdateRequest.getDefaultInstance(),
                    ProcessOuterClass.UpdateResponse.parser(), NOW.plusSeconds(5)))
                    .isInstanceOf(E2bDataPlaneException.class)
                    .hasMessageContaining("truncated");
            server.take();

            server.enqueue(200, new byte[]{1, 0, 0, 0, 0});
            assertThatThrownBy(() -> transport(128).unary(endpoint(server), "process.Process", "Update",
                    ProcessOuterClass.UpdateRequest.getDefaultInstance(),
                    ProcessOuterClass.UpdateResponse.parser(), NOW.plusSeconds(5)))
                    .isInstanceOf(E2bDataPlaneException.class)
                    .hasMessageContaining("compression");
            server.take();

            assertThatThrownBy(() -> transport(128).unary(endpoint(server), "process.Process", "Update",
                    ProcessOuterClass.UpdateRequest.getDefaultInstance(),
                    ProcessOuterClass.UpdateResponse.parser(), NOW.minusSeconds(1)))
                    .isInstanceOf(E2bDataPlaneException.class)
                    .hasMessageContaining("deadline");
        }
    }

    @Test
    void rejectsProductionTokenDeliveryToAHostNotBoundToTheSandbox() {
        var endpoint = new E2bConnectRpcTransport.Endpoint(
                URI.create("https://attacker.example.test"), "sandbox-123", "envd-secret", "traffic-secret");

        assertThatThrownBy(() -> transport(128).unary(endpoint, "process.Process", "Update",
                ProcessOuterClass.UpdateRequest.getDefaultInstance(),
                ProcessOuterClass.UpdateResponse.parser(), NOW.plusSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not belong");
    }

    private static E2bConnectRpcTransport transport(int maxMessageBytes) {
        return new E2bConnectRpcTransport(Duration.ofSeconds(5), maxMessageBytes,
                Clock.fixed(NOW, ZoneOffset.UTC), true);
    }

    private static E2bConnectRpcTransport.Endpoint endpoint(FixtureServer server) {
        return new E2bConnectRpcTransport.Endpoint(
                server.baseUri(), "sandbox-123", "envd-secret", "traffic-secret");
    }

    private static <T extends MessageLite> T parseFirst(byte[] framed, com.google.protobuf.Parser<T> parser)
            throws Exception {
        int length = ByteBuffer.wrap(framed, 1, 4).getInt();
        return parser.parseFrom(framed, 5, length);
    }

    private static <T extends MessageLite> java.util.List<T> parseMessages(
            byte[] framed,
            com.google.protobuf.Parser<T> parser
    ) throws Exception {
        java.util.List<T> result = new java.util.ArrayList<>();
        int offset = 0;
        while (offset < framed.length) {
            int length = ByteBuffer.wrap(framed, offset + 1, 4).getInt();
            result.add(parser.parseFrom(framed, offset + 5, length));
            offset += 5 + length;
        }
        return result;
    }

    private static byte[] frames(Object... values) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (Object value : values) {
            if (value instanceof MessageLite message) {
                writeFrame(output, 0, message.toByteArray());
            } else if (value instanceof EndStream end) {
                writeFrame(output, 2, end.json().getBytes(StandardCharsets.UTF_8));
            }
        }
        return output.toByteArray();
    }

    private static EndStream endStream(String json) {
        return new EndStream(json);
    }

    private static void writeFrame(ByteArrayOutputStream output, int flags, byte[] body) throws IOException {
        output.write(flags);
        output.write(ByteBuffer.allocate(4).putInt(body.length).array());
        output.write(body);
    }

    private record EndStream(String json) {
    }

    private record Response(int status, byte[] body) {
    }

    private record CapturedRequest(
            String path,
            String contentType,
            String accessToken,
            String trafficToken,
            String sandboxId,
            String sandboxPort,
            String authorization,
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
                    exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    exchange.getRequestHeaders().getFirst("X-Access-Token"),
                    exchange.getRequestHeaders().getFirst("E2B-Traffic-Access-Token"),
                    exchange.getRequestHeaders().getFirst("E2b-Sandbox-Id"),
                    exchange.getRequestHeaders().getFirst("E2b-Sandbox-Port"),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestBody().readAllBytes()));
            Response response = responses.remove();
            exchange.getResponseHeaders().add("Content-Type", "application/connect+proto");
            exchange.sendResponseHeaders(response.status(), response.body().length);
            exchange.getResponseBody().write(response.body());
            exchange.close();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
