package io.saasforge.app.agent.mcp;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import static org.assertj.core.api.Assertions.assertThat;

class AgentMcpProtocolTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final List<StreamableHttpAgentMcpClient.HttpTransportRequest> sent = new ArrayList<>();

    @Test
    void discoversPaginatedToolsResourcesAndPromptsWithNegotiatedSessionAndNotificationFirstSse() {
        var client = client((request, body) -> {
            String kind = "resources/templates/list".equals(body.path("method").asText())
                    ? "resourceTemplates" : body.path("method").asText().split("/")[0];
            ObjectNode result = mapper.createObjectNode();
            result.set(kind, mapper.createArrayNode().add(mapper.createObjectNode().put("name", kind + sent.size())));
            if (body.path("params").path("cursor").isMissingNode()) {
                result.put("nextCursor", "page2");
            }
            ObjectNode reply = mapper.createObjectNode().put("jsonrpc", "2.0");
            reply.set("id", body.get("id"));
            reply.set("result", result);
            return new StreamableHttpAgentMcpClient.HttpTransportResponse(200, "text/event-stream",
                    "event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{}}\n\n"
                            + "data: " + reply + "\n\n");
        });
        var result = client.discover(connection(), Duration.ofSeconds(3));
        assertThat(result.failureCode()).isNull();
        assertThat(result.tools()).hasSize(2);
        assertThat(result.resources()).hasSize(2);
        assertThat(result.prompts()).hasSize(2);
        assertThat(result.resourceTemplates()).hasSize(2);
        assertThat(sent).hasSize(11);
        assertThat(sent.getFirst().headers()).doesNotContainKeys("Mcp-Session-Id", "Mcp-Protocol-Version");
        assertThat(sent.get(1).body()).contains("notifications/initialized");
        assertThat(sent.get(1).headers()).containsEntry("Mcp-Session-Id", "fixture-session")
                .containsEntry("Mcp-Protocol-Version", "2025-06-18");
        assertThat(sent.getLast().method()).isEqualTo("DELETE");
    }

    @Test
    void rejectsRedirectWithoutForwardingSessionOrCredentials() {
        var client = client((request, body) -> new StreamableHttpAgentMcpClient.HttpTransportResponse(302,
                "text/plain", "https://different-host.example"));
        assertThat(client.discover(connection(), Duration.ofSeconds(3)).failureCode()).isEqualTo("MCP_REDIRECT_DENIED");
        assertThat(sent).allSatisfy(request -> assertThat(request.uri().getHost()).isEqualTo("mcp.example.com"));
        assertThat(sent).hasSize(4); // initialize, initialized, list, best-effort delete
    }

    @Test
    void boundsResponsesAndRejectsRepeatingPaginationCursor() {
        var huge = client((request, body) -> new StreamableHttpAgentMcpClient.HttpTransportResponse(200,
                "application/json", "x".repeat(StreamableHttpAgentMcpClient.MAX_RESPONSE_BYTES + 1)));
        assertThat(huge.discover(connection(), Duration.ofSeconds(3)).failureCode()).isEqualTo("MCP_RESPONSE_TOO_LARGE");
        sent.clear();
        var looping = client((request, body) -> reply(body, mapper.createObjectNode()
                .put("nextCursor", "same").set("tools", mapper.createArrayNode())));
        assertThat(looping.discover(connection(), Duration.ofSeconds(3)).failureCode()).isEqualTo("MCP_PAGINATION_INVALID");
        assertThat(sent).hasSize(5);
    }

    @Test
    void session404FailsWithoutReplayingUnknownOperation() {
        var client = client((request, body) -> new StreamableHttpAgentMcpClient.HttpTransportResponse(404,
                "text/plain", "expired"));
        assertThat(client.discover(connection(), Duration.ofSeconds(3)).failureCode()).isEqualTo("MCP_SESSION_EXPIRED");
        assertThat(sent.stream().filter(request -> request.body().contains("\"method\":\"initialize\""))).hasSize(1);
    }

    @Test
    void schemaDriftPreventsToolsCallWithinInitializedSession() {
        var client = client((request, body) -> {
            ObjectNode tool = mapper.createObjectNode().put("name", "lookup");
            tool.set("inputSchema", mapper.createObjectNode().put("type", "object"));
            ObjectNode result = mapper.createObjectNode();
            result.set("tools", mapper.createArrayNode().add(tool));
            return reply(body, result);
        });
        var context = org.mockito.Mockito.mock(io.saasforge.security.SecurityContext.class);
        org.mockito.Mockito.when(context.appId()).thenReturn(22L);
        org.mockito.Mockito.when(context.tenantId()).thenReturn(11L);
        var result = client.callTool(new io.saasforge.agent.port.mcp.AgentMcpToolCallCommand(connection(), context,
                "lookup", mapper.createObjectNode(), Duration.ofSeconds(2), "controlled-call", "a".repeat(64)));
        assertThat(result.isError()).isTrue();
        assertThat(result.structuredContent().path("errorCode").asText()).isEqualTo("MCP_TOOL_SCHEMA_DRIFT");
        assertThat(sent).noneSatisfy(request -> assertThat(request.body()).contains("tools/call"));
    }

    private StreamableHttpAgentMcpClient client(BiFunction<StreamableHttpAgentMcpClient.HttpTransportRequest,
            JsonNode, StreamableHttpAgentMcpClient.HttpTransportResponse> responder) {
        return new StreamableHttpAgentMcpClient(mapper, request -> {
            sent.add(request);
            try {
                if ("DELETE".equals(request.method())) {
                    return new StreamableHttpAgentMcpClient.HttpTransportResponse(405, null, "");
                }
                JsonNode body = mapper.readTree(request.body());
                if ("initialize".equals(body.path("method").asText())) {
                    ObjectNode result = mapper.createObjectNode().put("protocolVersion", "2025-06-18");
                    result.set("capabilities", mapper.readTree("{\"tools\":{},\"resources\":{},\"prompts\":{}}"));
                    var initialized = reply(body, result);
                    return new StreamableHttpAgentMcpClient.HttpTransportResponse(200, "application/json",
                            initialized.body(), "fixture-session");
                }
                if ("notifications/initialized".equals(body.path("method").asText())) {
                    return new StreamableHttpAgentMcpClient.HttpTransportResponse(202, null, "");
                }
                return responder.apply(request, body);
            } catch (tools.jackson.core.JacksonException exception) {
                throw new AssertionError(exception);
            }
        }, new UnauthenticatedAgentMcpCredentials(),
                new AgentMcpNetworkPolicy(Set.of(), host -> new InetAddress[] {InetAddress.getByAddress(new byte[] {8,8,8,8})}));
    }

    private StreamableHttpAgentMcpClient.HttpTransportResponse reply(JsonNode request, JsonNode result) {
        ObjectNode response = mapper.createObjectNode().put("jsonrpc", "2.0");
        response.set("id", request.get("id"));
        response.set("result", result);
        return new StreamableHttpAgentMcpClient.HttpTransportResponse(200, "application/json", response.toString());
    }

    private AgentMcpConnection connection() {
        return AgentMcpConnection.create(1L, MetadataOwner.tenant(22L, 11L), "registry", "Registry", null,
                AgentMcpTransport.STREAMABLE_HTTP, "https://mcp.example.com/mcp",
                mapper.createObjectNode(), PrincipalType.SYS_USER, 501L, Instant.parse("2026-09-08T00:00:00Z"));
    }
}
