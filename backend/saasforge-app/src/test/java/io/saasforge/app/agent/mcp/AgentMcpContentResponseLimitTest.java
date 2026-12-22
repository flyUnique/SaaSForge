package io.saasforge.app.agent.mcp;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.mcp.AgentMcpContextDecoder;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.skill.AgentSkillExternalReference;
import io.saasforge.agent.port.mcp.AgentMcpPromptGetCommand;
import io.saasforge.agent.port.mcp.AgentMcpResourceReadCommand;
import io.saasforge.agent.port.mcp.AgentMcpToolCallCommand;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentMcpContentResponseLimitTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final AgentRuntimeScope scope = new AgentRuntimeScope(11L, 22L);

    @ParameterizedTest
    @CsvSource({"resources/read,false", "resources/read,true", "prompts/get,false", "prompts/get,true"})
    void readsTwoLegalAttachmentsAboveLegacyWireLimitOverRealHttp(String method, boolean sse) throws Exception {
        String blob = Base64.getEncoder().encodeToString(new byte[200 * 1024]);
        ObjectNode result = mapper.createObjectNode();
        var entries = result.putArray(method.equals("resources/read") ? "contents" : "messages");
        for (int index = 0; index < 2; index++) {
            ObjectNode resource = mapper.createObjectNode().put("uri",
                            method.equals("resources/read") ? "context://media" : "context://media/" + index)
                    .put("mimeType", "application/octet-stream").put("blob", blob);
            if (method.equals("resources/read")) entries.add(resource);
            else entries.addObject().put("role", "user").putObject("content")
                    .put("type", "resource").set("resource", resource);
        }
        AtomicInteger wireBytes = new AtomicInteger();
        try (var fixture = new HttpFixture(method, result, sse, wireBytes)) {
            JsonNode contents = read(fixture.client(), method);
            assertThat(contents).hasSize(2);
            assertThat(contents.toString()).contains(blob);
            var reference = new AgentSkillExternalReference(method.equals("resources/read")
                    ? AgentSkillExternalReference.Kind.MCP_RESOURCE : AgentSkillExternalReference.Kind.MCP_PROMPT,
                    "context", method.equals("resources/read") ? "context://media" : "media", Map.of(), true);
            var payload = new AgentMcpContextDecoder().decode(reference, contents);
            assertThat(payload.attachments()).hasSize(2);
            assertThat(payload.attachments().stream().mapToLong(attachment -> attachment.sizeBytes()).sum()).isEqualTo(409_600L);
            assertThat(wireBytes.get()).isGreaterThan(512 * 1024).isLessThan(2 * 1024 * 1024);
        }
    }

    @ParameterizedTest
    @CsvSource({"resources/read,false", "resources/read,true", "prompts/get,false", "prompts/get,true"})
    void rejectsContentWireResponsesAboveTwoMiBOverRealHttp(String method, boolean sse) throws Exception {
        ObjectNode result = mapper.createObjectNode().put("oversized", "x".repeat(2 * 1024 * 1024));
        try (var fixture = new HttpFixture(method, result, sse, new AtomicInteger())) {
            assertThat(read(fixture.client(), method).get(0).path("errorCode").asText())
                    .isEqualTo("MCP_RESPONSE_TOO_LARGE");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"initialize", "tools/list", "resources/list", "resources/templates/list", "prompts/list", "tools/call"})
    void otherRpcResponsesKeepLegacyWireLimitOverRealHttp(String method) throws Exception {
        ObjectNode result = mapper.createObjectNode().put("oversized", "x".repeat(512 * 1024));
        try (var fixture = new HttpFixture(method, result, false, new AtomicInteger())) {
            var client = fixture.client();
            if (method.equals("tools/call")) {
                var context = mock(SecurityContext.class);
                when(context.appId()).thenReturn(22L);
                when(context.tenantId()).thenReturn(11L);
                var response = client.callTool(new AgentMcpToolCallCommand(connection(), context, "lookup",
                        mapper.createObjectNode(), Duration.ofSeconds(3), "fixture-call"));
                assertThat(response.structuredContent().path("errorCode").asText()).isEqualTo("MCP_RESPONSE_TOO_LARGE");
            } else {
                assertThat(client.discover(connection(), Duration.ofSeconds(3)).failureCode()).isEqualTo("MCP_RESPONSE_TOO_LARGE");
            }
        }
    }

    private JsonNode read(StreamableHttpAgentMcpClient client, String method) {
        var identity = new AgentRunIdentitySnapshot(22L, "context", "Context", 1L, 11L,
                PrincipalType.SYS_USER, 501L, AuthenticationMethod.BEARER, 601L, "context-trace",
                "a".repeat(64), "b".repeat(64), "c".repeat(64), "d".repeat(64));
        if (method.equals("resources/read")) {
            return client.readResource(new AgentMcpResourceReadCommand(connection(), scope, identity,
                    "context://media", Duration.ofSeconds(3), "fixture-read")).contents();
        }
        return client.getPrompt(new AgentMcpPromptGetCommand(connection(), scope, identity, "media", Map.of(),
                Duration.ofSeconds(3), "fixture-prompt")).messages();
    }

    private AgentMcpConnection connection() {
        return AgentMcpConnection.create(1L, MetadataOwner.tenant(22L, 11L), "context", "Context", null,
                AgentMcpTransport.STREAMABLE_HTTP, "https://mcp.example.com/mcp",
                mapper.createObjectNode(), PrincipalType.SYS_USER, 501L, Instant.parse("2026-09-30T00:00:00Z"));
    }

    /** Bridge only the fixture URL to local HTTP; both production client and pinned response reader execute. */
    private final class HttpFixture implements AutoCloseable {
        private final HttpServer server;

        private HttpFixture(String target, ObjectNode targetResult, boolean sse, AtomicInteger wireBytes) throws Exception {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/mcp", exchange -> {
                try {
                    JsonNode request = mapper.readTree(exchange.getRequestBody());
                    String method = request.path("method").asText();
                    if (method.equals("notifications/initialized")) {
                        exchange.sendResponseHeaders(202, -1);
                        return;
                    }
                    ObjectNode result;
                    if (method.equals(target)) {
                        result = targetResult;
                    } else if (method.equals("initialize")) {
                        result = mapper.createObjectNode().put("protocolVersion", "2025-06-18");
                        result.putObject("capabilities").putObject("resources");
                        ((ObjectNode) result.get("capabilities")).putObject("prompts");
                        ((ObjectNode) result.get("capabilities")).putObject("tools");
                    } else {
                        result = mapper.createObjectNode();
                        result.putArray(method.equals("resources/templates/list") ? "resourceTemplates" : method.split("/")[0]);
                    }
                    ObjectNode envelope = mapper.createObjectNode().put("jsonrpc", "2.0");
                    envelope.set("id", request.get("id"));
                    envelope.set("result", result);
                    boolean eventStream = sse && method.equals(target);
                    byte[] bytes = (eventStream ? "data: " + envelope + "\n\n" : envelope.toString()).getBytes(StandardCharsets.UTF_8);
                    if (method.equals(target)) wireBytes.set(bytes.length);
                    exchange.getResponseHeaders().set("Content-Type", eventStream ? "text/event-stream" : "application/json");
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().write(bytes);
                } finally {
                    exchange.close();
                }
            });
            server.start();
        }

        private StreamableHttpAgentMcpClient client() {
            var pinned = new PinnedAgentMcpHttpTransport();
            return new StreamableHttpAgentMcpClient(mapper, request -> pinned.post(
                    new StreamableHttpAgentMcpClient.HttpTransportRequest(
                            URI.create("http://fixture.invalid:" + server.getAddress().getPort() + "/mcp"),
                            request.headers(), request.body(), request.timeout(), List.of(InetAddress.getLoopbackAddress()),
                            request.method(), request.maxResponseBytes())),
                    new UnauthenticatedAgentMcpCredentials(),
                    new AgentMcpNetworkPolicy(Set.of(), host -> new InetAddress[] {InetAddress.getByAddress(new byte[] {8, 8, 8, 8})}));
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
