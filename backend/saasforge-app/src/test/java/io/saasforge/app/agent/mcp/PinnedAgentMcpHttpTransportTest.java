package io.saasforge.app.agent.mcp;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The raw transport fixture uses local HTTP; production connections themselves require HTTPS. */
class PinnedAgentMcpHttpTransportTest {
    @Test
    void returnsMatchedSseResponseBeforeServerClosesStream() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        CountDownLatch release = new CountDownLatch(1);
        String event = "data: {\"jsonrpc\":\"2.0\",\"id\":\"fixture\",\"result\":{}}\n\n";
        server.createContext("/mcp", exchange -> {
            try {
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write(event.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            var response = new PinnedAgentMcpHttpTransport().post(request(server, Duration.ofSeconds(1)));
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo(event);
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    void dialsPinnedAddressPreservesHostAndNeverFollowsRedirect() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        AtomicReference<String> host = new AtomicReference<>();
        AtomicInteger followed = new AtomicInteger();
        server.createContext("/mcp", exchange -> {
            host.set(exchange.getRequestHeaders().getFirst("Host"));
            exchange.getResponseHeaders().set("Location", "/other");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/other", exchange -> { followed.incrementAndGet(); exchange.close(); });
        server.start();
        try {
            var result = new PinnedAgentMcpHttpTransport().post(request(server, Duration.ofSeconds(2)));
            assertThat(result.statusCode()).isEqualTo(302);
            assertThat(host).hasValue("fixture.invalid:" + server.getAddress().getPort());
            assertThat(followed).hasValue(0);
        } finally { server.stop(0); }
    }

    @Test
    void boundsRealBodyReadAndCancelsUnfinishedResponseAtDeadline() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        AtomicInteger requests = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        server.createContext("/mcp", exchange -> {
            try {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, 0);
                if (requests.incrementAndGet() == 1) {
                    exchange.getResponseBody().write(new byte[StreamableHttpAgentMcpClient.MAX_RESPONSE_BYTES + 1]);
                    exchange.getResponseBody().flush();
                    release.await();
                } else {
                    exchange.getResponseBody().write('{');
                    exchange.getResponseBody().flush();
                    release.await();
                }
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        });
        server.start();
        try {
            var transport = new PinnedAgentMcpHttpTransport();
            assertThatThrownBy(() -> transport.post(request(server, Duration.ofSeconds(2))))
                    .hasMessage("MCP_RESPONSE_TOO_LARGE");
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                    assertThatThrownBy(() -> transport.post(request(server, Duration.ofMillis(100))))
                            .isInstanceOf(AgentMcpClientException.class));
            assertThat(requests).hasValue(2);
        } finally { release.countDown(); server.stop(0); }
    }

    @Test
    void repliesToPingBeforeInitializationAndOperationResultsAreAvailable() throws Exception {
        assertServerRequestAnswered(true, "ping", "42");
        assertServerRequestAnswered(false, "ping", "\"server-ping\"");
    }

    @Test
    void refusesUnsupportedServerRequestWithoutInvokingUnadvertisedCapability() throws Exception {
        assertServerRequestAnswered(false, "sampling/createMessage", "\"server-sampling\"");
    }

    @Test
    void doesNotSendServerReplyWhenTheProtocolSessionCannotReauthorize() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        var received = new AtomicInteger();
        var revalidated = new AtomicInteger();
        server.createContext("/mcp", exchange -> {
            received.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            var body = ("data: {\"jsonrpc\":\"2.0\",\"id\":42,\"method\":\"ping\"}\n\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var authority = new io.saasforge.agent.port.mcp.AgentMcpCredentialResolver.Session() {
                @Override
                public <T> T dispatch(Duration remaining, java.util.function.BiFunction<Map<String, String>, Duration, T> wire) {
                    revalidated.incrementAndGet();
                    throw new AgentMcpClientException("MCP_CREDENTIAL_AUTHORITY_DENIED");
                }
            };
            var request = new StreamableHttpAgentMcpClient.HttpTransportRequest(
                    URI.create("http://fixture.invalid:" + server.getAddress().getPort() + "/mcp"),
                    Map.of("Authorization", "Bearer fixture-v1"),
                    "{\"jsonrpc\":\"2.0\",\"id\":\"fixture\",\"method\":\"initialize\"}", Duration.ofSeconds(2),
                    List.of(InetAddress.getLoopbackAddress()), "POST", StreamableHttpAgentMcpClient.MAX_RESPONSE_BYTES, authority);
            assertThatThrownBy(() -> new PinnedAgentMcpHttpTransport().post(request)).hasMessage("MCP_CREDENTIAL_AUTHORITY_DENIED");
            assertThat(revalidated).hasValue(1);
            assertThat(received).hasValue(1);
        } finally {
            server.stop(0);
        }
    }

    private void assertServerRequestAnswered(boolean initializing, String serverMethod, String idJson) throws Exception {
        var mapper = new tools.jackson.databind.json.JsonMapper();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        CountDownLatch replied = new CountDownLatch(1);
        AtomicReference<tools.jackson.databind.JsonNode> reply = new AtomicReference<>();
        AtomicReference<String> session = new AtomicReference<>();
        AtomicReference<String> version = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicInteger requests = new AtomicInteger();
        server.createContext("/mcp", exchange -> {
            try {
                requests.incrementAndGet();
                var body = mapper.readTree(exchange.getRequestBody());
                if (!body.has("method")) {
                    reply.set(body);
                    session.set(exchange.getRequestHeaders().getFirst("Mcp-Session-Id"));
                    version.set(exchange.getRequestHeaders().getFirst("Mcp-Protocol-Version"));
                    authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                    exchange.sendResponseHeaders(202, -1);
                    replied.countDown();
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.getResponseHeaders().set("Mcp-Session-Id", "fixture-session");
                exchange.sendResponseHeaders(200, 0);
                String ping = "data: {\"jsonrpc\":\"2.0\",\"id\":" + idJson
                        + ",\"method\":\"" + serverMethod + "\"}\n\n";
                exchange.getResponseBody().write(ping.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                if (replied.await(2, java.util.concurrent.TimeUnit.SECONDS)) {
                    String result = "data: {\"jsonrpc\":\"2.0\",\"id\":\"fixture\",\"result\":{}}\n\n";
                    exchange.getResponseBody().write(result.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    exchange.getResponseBody().flush();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            var headers = new java.util.LinkedHashMap<>(Map.of("Content-Type", "application/json",
                    "Accept", "application/json, text/event-stream", "Authorization", "Bearer controlled-fixture"));
            if (!initializing) {
                headers.put("Mcp-Protocol-Version", "2025-06-18");
                headers.put("Mcp-Session-Id", "fixture-session");
            }
            var request = new StreamableHttpAgentMcpClient.HttpTransportRequest(
                    URI.create("http://fixture.invalid:" + server.getAddress().getPort() + "/mcp"), headers,
                    "{\"jsonrpc\":\"2.0\",\"id\":\"fixture\",\"method\":\""
                            + (initializing ? "initialize" : "tools/list") + "\"}", Duration.ofSeconds(1),
                    List.of(InetAddress.getLoopbackAddress()), "POST");
            var response = new PinnedAgentMcpHttpTransport().post(request);
            assertThat(response.body()).contains("\"id\":\"fixture\",\"result\":{}");
            assertThat(reply.get().get("id")).isEqualTo(mapper.readTree(idJson));
            if (serverMethod.equals("ping")) {
                assertThat(reply.get().path("result")).isEqualTo(mapper.createObjectNode());
                assertThat(reply.get().has("error")).isFalse();
            } else {
                assertThat(reply.get().path("error").path("code").asInt()).isEqualTo(-32601);
                assertThat(reply.get().has("result")).isFalse();
            }
            assertThat(session).hasValue("fixture-session");
            assertThat(version.get()).isEqualTo(initializing ? null : "2025-06-18");
            assertThat(authorization).hasValue("Bearer controlled-fixture");
            assertThat(requests).hasValue(2);
        } finally {
            replied.countDown();
            server.stop(0);
        }
    }

    @Test
    void boundsInboundNotificationsAndPingRepliesEvenWhenServerKeepsStreamOpen() throws Exception {
        assertServerMessageLimit(false, 257, "MCP_SERVER_MESSAGE_LIMIT", 0);
        assertServerMessageLimit(true, 33, "MCP_SERVER_REQUEST_LIMIT", 32);
    }

    private void assertServerMessageLimit(boolean ping, int count, String expectedCode, int expectedReplies) throws Exception {
        var mapper = new tools.jackson.databind.json.JsonMapper();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger replies = new AtomicInteger();
        server.createContext("/mcp", exchange -> {
            try {
                var body = mapper.readTree(exchange.getRequestBody());
                if (body.has("result")) {
                    replies.incrementAndGet();
                    exchange.sendResponseHeaders(202, -1);
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                StringBuilder events = new StringBuilder();
                for (int index = 0; index < count; index++) {
                    events.append("data: {\"jsonrpc\":\"2.0\",\"method\":\"")
                            .append(ping ? "ping" : "notifications/progress").append('"');
                    if (ping) {
                        events.append(",\"id\":").append(index);
                    }
                    events.append("}\n\n");
                }
                exchange.getResponseBody().write(events.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            assertThatThrownBy(() -> new PinnedAgentMcpHttpTransport().post(request(server, Duration.ofSeconds(3))))
                    .hasMessage(expectedCode);
            assertThat(replies).hasValue(expectedReplies);
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    private StreamableHttpAgentMcpClient.HttpTransportRequest request(HttpServer server, Duration timeout) {
        return new StreamableHttpAgentMcpClient.HttpTransportRequest(
                URI.create("http://fixture.invalid:" + server.getAddress().getPort() + "/mcp"),
                Map.of("Content-Type", "application/json"), "{\"jsonrpc\":\"2.0\",\"id\":\"fixture\"}", timeout,
                List.of(InetAddress.getLoopbackAddress()), "POST");
    }
}
