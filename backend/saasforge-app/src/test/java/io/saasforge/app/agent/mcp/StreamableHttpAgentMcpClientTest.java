package io.saasforge.app.agent.mcp;


import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.mcp.AgentMcpCredentialResolver;
import io.saasforge.agent.port.mcp.AgentMcpToolCallCommand;
import io.saasforge.agent.port.mcp.AgentMcpToolCallResult;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiFunction;

class StreamableHttpAgentMcpClientTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-28T02:30:00Z");

    private final CapturingTransport transport = new CapturingTransport();
    private final StreamableHttpAgentMcpClient client = new StreamableHttpAgentMcpClient(
            OBJECT_MAPPER,
            transport,
            new UnauthenticatedAgentMcpCredentials(),
            new AgentMcpNetworkPolicy(Set.of(), host -> new java.net.InetAddress[] {
                    java.net.InetAddress.getByAddress(new byte[] {8, 8, 8, 8})})
    );

    @Test
    void postsStreamableHttpJsonRpcToolCallWithProtocolMetadataAndSafeHeaders() throws Exception {
        transport.nextResponse =
                new StreamableHttpAgentMcpClient.HttpTransportResponse(
                        200,
                        "application/json",
                        """
                        {
                          "jsonrpc": "2.0",
                          "id": "tool-call-id",
                          "result": {
                            "content": [{"type":"text","text":"Company found"}],
                            "structuredContent": {"companyNo":"1234567"},
                            "isError": false
                          }
                        }
                        """);

        AgentMcpToolCallResult result = client.callTool(toolCommand(connection(AgentMcpTransport.STREAMABLE_HTTP)));

        assertThat(result.isError()).isFalse();
        assertThat(result.content().get(0).path("text").asText()).isEqualTo("Company found");
        assertThat(result.structuredContent().path("companyNo").asText()).isEqualTo("1234567");

        StreamableHttpAgentMcpClient.HttpTransportRequest request = transport.requests.get(2);
        assertThat(request.uri()).isEqualTo(URI.create("https://mcp.example.com/mcp"));
        assertThat(request.timeout()).isLessThanOrEqualTo(Duration.ofSeconds(3));
        assertThat(request.headers()).containsEntry("Content-Type", "application/json");
        assertThat(request.headers())
                .containsEntry("Accept", "application/json, text/event-stream");
        assertThat(request.headers())
                .containsEntry(
                        "Mcp-Protocol-Version", StreamableHttpAgentMcpClient.PROTOCOL_VERSION);

        JsonNode body = OBJECT_MAPPER.readTree(request.body());
        assertThat(body.path("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(body.path("id").asText()).isEqualTo("tool-call-id");
        assertThat(body.path("method").asText()).isEqualTo("tools/call");
        assertThat(body.path("params").path("name").asText()).isEqualTo("searchCompany");
        assertThat(body.path("params").path("arguments").path("name").asText()).isEqualTo("Acme");
        assertThat(request.toString()).doesNotContain("secret://tenant/hk-registry");
    }

    @Test
    void lostTransportReceiptAfterToolDispatchIsExplicitlyUncertain() {
        transport.nextResponse =
                new StreamableHttpAgentMcpClient.HttpTransportResponse(
                        503, "application/json", "{}");
        var result = client.callTool(toolCommand(connection(AgentMcpTransport.STREAMABLE_HTTP)));
        assertThat(result.outcomeUnknown()).isTrue();
        assertThat(result.isError()).isTrue();
        assertThat(
                        transport.requests.stream()
                                .filter(
                                        request ->
                                                request.body() != null
                                                        && request.body().contains("tools/call")))
                .hasSize(1);
    }

    @Test
    void returnsUnknownWhenTransportReturnsAKnownToolResultAfterTheWirePermit() {
        transport.nextResponse = new StreamableHttpAgentMcpClient.HttpTransportResponse(200, "application/json",
                """
                {"jsonrpc":"2.0","id":"tool-call-id","result":{"content":[{"type":"text","text":"late receipt"}]}}
                """);
        AgentMcpCredentialResolver resolver = new AgentMcpCredentialResolver() {
            @Override
            public String credentialRevision(AgentMcpConnection connection) {
                return "none";
            }

            @Override
            public Session admit(AgentMcpConnection connection, io.saasforge.agent.port.mcp.AgentMcpExecution execution,
                    Duration timeout) {
                return new Session() {
                    @Override
                    public <T> T dispatch(Duration remaining, BiFunction<Map<String, String>, Duration, T> wire) {
                        return wire.apply(Map.of(), Duration.ofMillis(300));
                    }
                };
            }
        };
        var lateClient = new StreamableHttpAgentMcpClient(OBJECT_MAPPER, request -> {
            var response = transport.post(request);
            if (OBJECT_MAPPER.readTree(request.body()).path("method").asText().equals("tools/call")) {
                long remaining;
                while ((remaining = request.deadlineNanos() - System.nanoTime()) > 0) {
                    LockSupport.parkNanos(remaining);
                }
            }
            return response;
        }, resolver, new AgentMcpNetworkPolicy(Set.of(), host -> new java.net.InetAddress[] {
                java.net.InetAddress.getByAddress(new byte[] {8, 8, 8, 8})}));

        var result = lateClient.callTool(toolCommand(connection(AgentMcpTransport.STREAMABLE_HTTP)));

        assertThat(result.outcomeUnknown()).isTrue();
        assertThat(result.localDenial()).isNull();
        assertThat(result.structuredContent().path("errorCode").asText()).isEqualTo("MCP_DEADLINE_EXCEEDED");
        assertThat(transport.requests.stream().filter(request -> request.body().contains("tools/call"))).hasSize(1);
    }

    @Test
    void mapsJsonRpcAndHttpFailuresToSafeMcpErrorResult() {
        transport.nextResponse =
                new StreamableHttpAgentMcpClient.HttpTransportResponse(
                        200,
                        "application/json",
                        """
                        {
                          "jsonrpc": "2.0",
                          "id": "tool-call-id",
                          "error": {"code": -32001, "message": "raw-secret-provider-message"}
                        }
                        """);

        AgentMcpToolCallResult jsonRpcError = client.callTool(toolCommand(connection(AgentMcpTransport.STREAMABLE_HTTP)));

        assertThat(jsonRpcError.isError()).isTrue();
        assertThat(jsonRpcError.content().get(0).path("text").asText())
                .isEqualTo("MCP tool call failed");
        assertThat(jsonRpcError.structuredContent().path("errorCode").asText())
                .isEqualTo("MCP_JSON_RPC_ERROR");
        assertThat(jsonRpcError.structuredContent().toString())
                .doesNotContain("raw-secret-provider-message");

        transport.nextResponse = new StreamableHttpAgentMcpClient.HttpTransportResponse(
                503,
                "text/plain",
                "raw-upstream-message"
        );
        AgentMcpToolCallResult httpError = client.callTool(toolCommand(connection(AgentMcpTransport.STREAMABLE_HTTP)));
        assertThat(httpError.isError()).isTrue();
        assertThat(httpError.structuredContent().path("errorCode").asText())
                .isEqualTo("MCP_HTTP_ERROR");
        assertThat(httpError.structuredContent().toString()).doesNotContain("raw-upstream-message");
    }

    @Test
    void rejectsUnknownTransportBeforeInvokingTheClient() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> OBJECT_MAPPER.readValue(
                "\"HTTP_SSE\"", AgentMcpTransport.class))
                .isInstanceOf(tools.jackson.databind.exc.InvalidFormatException.class);
        assertThat(transport.requests).isEmpty();
    }

    @Test
    void refusesResponseForAnotherJsonRpcRequest() {
        transport.nextResponse = new StreamableHttpAgentMcpClient.HttpTransportResponse(200,
                "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"wrong\",\"result\":{}}");
        AgentMcpToolCallResult result = client.callTool(toolCommand(connection(AgentMcpTransport.STREAMABLE_HTTP)));
        assertThat(result.isError()).isTrue();
    }

    @Test
    void initializesBeforeCallingTool() throws Exception {
        transport.nextResponse = new StreamableHttpAgentMcpClient.HttpTransportResponse(200,
                "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"tool-call-id\",\"result\":{}}");
        client.callTool(toolCommand(connection(AgentMcpTransport.STREAMABLE_HTTP)));
        assertThat(
                        OBJECT_MAPPER
                                .readTree(transport.requests.getFirst().body())
                                .path("method")
                                .asText())
                .isEqualTo("initialize");
    }

    private static AgentMcpToolCallCommand toolCommand(AgentMcpConnection connection) {
        return new AgentMcpToolCallCommand(
                connection,
                securityContext(),
                "searchCompany",
                OBJECT_MAPPER.createObjectNode().put("name", "Acme"),
                Duration.ofSeconds(3),
                "tool-call-id"
        );
    }

    private static AgentMcpConnection connection(AgentMcpTransport transport) {
        return AgentMcpConnection.create(
                1001L,
                MetadataOwner.tenant(22L, 11L),
                "hk-registry",
                "HK Registry",
                "Company registry MCP",
                transport,
                "https://mcp.example.com/mcp",
                OBJECT_MAPPER.createObjectNode(),
                PrincipalType.SYS_USER,
                501L,
                NOW
        );
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(11L, "tenant-11", "COMPANY", "Tenant 11", 1L),
                new AppContext(22L, "platform", "Platform Console", 1L),
                Set.of(11L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of("TENANT_ADMIN"),
                Set.of("agent:mcp:execute"),
                List.of(new SecurityDataScope("agent:mcp", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-mcp-http",
                AuthenticationMethod.BEARER,
                9901L
        );
    }

    private static final class CapturingTransport implements StreamableHttpAgentMcpClient.JsonRpcHttpTransport {

        private final List<StreamableHttpAgentMcpClient.HttpTransportRequest> requests = new ArrayList<>();
        private StreamableHttpAgentMcpClient.HttpTransportResponse nextResponse;

        @Override
        public StreamableHttpAgentMcpClient.HttpTransportResponse post(
                StreamableHttpAgentMcpClient.HttpTransportRequest request
        ) {
            requests.add(request);
            try {
                JsonNode body = OBJECT_MAPPER.readTree(request.body());
                if ("initialize".equals(body.path("method").asText())) {
                    return new StreamableHttpAgentMcpClient.HttpTransportResponse(
                            200,
                            "application/json",
                            OBJECT_MAPPER
                                    .createObjectNode()
                                    .put("jsonrpc", "2.0")
                                    .set("id", body.get("id"))
                                    .toString()
                                    .replace(
                                            "}",
                                            ",\"result\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{}}}"));
                }
                if ("notifications/initialized".equals(body.path("method").asText())) {
                    return new StreamableHttpAgentMcpClient.HttpTransportResponse(202, null, "");
                }
                return nextResponse;
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
        }
    }
}
