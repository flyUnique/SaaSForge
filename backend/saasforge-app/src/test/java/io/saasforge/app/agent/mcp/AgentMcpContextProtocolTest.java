package io.saasforge.app.agent.mcp;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.mcp.AgentMcpResourceReadCommand;
import io.saasforge.agent.port.mcp.AgentMcpPromptGetCommand;
import io.saasforge.agent.port.mcp.AgentMcpPromptGetResult;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentMcpContextProtocolTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final List<StreamableHttpAgentMcpClient.HttpTransportRequest> sent = new ArrayList<>();
    private final AgentRuntimeScope scope = new AgentRuntimeScope(11L, 22L);

    @Test
    void discoveryRequestsResourceTemplatesWhenResourcesAreSupported() {
        var client = client(capability("resources"), request -> reply(request,
                mapper.createObjectNode().set("resources/templates/list".equals(request.path("method").asText())
                        ? "resourceTemplates" : "resources", mapper.createArrayNode())));

        var result = client.discover(connection(22L, 11L), Duration.ofSeconds(2));

        assertThat(result.failureCode()).isNull();
        assertThat(sent).anySatisfy(request -> assertThat(request.body()).contains("resources/templates/list"));
    }

    @Test
    void templateDiscoveryKeepsPaginatedTemplatesSeparateFromResources() {
        var client = client(capability("resources"), request -> {
            if ("resources/list".equals(request.path("method").asText())) {
                return reply(request, mapper.createObjectNode().set("resources", mapper.createArrayNode()
                        .add(mapper.createObjectNode().put("uri", "context://plain").put("name", "Plain"))));
            }
            ObjectNode result = mapper.createObjectNode();
            boolean first = !request.path("params").has("cursor");
            result.set("resourceTemplates", mapper.createArrayNode().add(mapper.createObjectNode()
                    .put("uriTemplate", first ? "context://guide/{topic}" : "context://article/{id}")
                    .put("name", first ? "Guide" : "Article")));
            if (first) result.put("nextCursor", "templates-2");
            return reply(request, result);
        });

        var result = client.discover(connection(22L, 11L), Duration.ofSeconds(2));

        assertThat(result.failureCode()).isNull();
        assertThat(result.resources()).hasSize(1);
        assertThat(result.resourceTemplates()).hasSize(2);
        assertThat(result.resourceTemplates().get(1).path("uriTemplate").asText()).isEqualTo("context://article/{id}");
        assertThat(sent).allSatisfy(request -> assertThat(request.uri().toString()).isEqualTo("https://mcp.example.com/mcp"));
    }

    @Test
    void templateDiscoveryOnlyDowngradesMethodNotFoundAndNeverOtherErrors() {
        for (int code : new int[] {-32601, -32602, -32001}) {
            sent.clear();
            var client = client(capability("resources"), request ->
                    "resources/templates/list".equals(request.path("method").asText())
                            ? rpcError(request, code)
                            : reply(request, mapper.createObjectNode().set("resources", mapper.createArrayNode())));

            var result = client.discover(connection(22L, 11L), Duration.ofSeconds(2));

            assertThat(result.failureCode()).isEqualTo(code == -32601 ? null : "MCP_JSON_RPC_ERROR");
            assertThat(result.resourceTemplates()).isEmpty();
            assertThat(result.toString()).doesNotContain("provider-secret");
        }
        var client = client(capability("resources"), request ->
                "resources/templates/list".equals(request.path("method").asText())
                        ? new StreamableHttpAgentMcpClient.HttpTransportResponse(503, "text/plain", "secret")
                        : reply(request, mapper.createObjectNode().set("resources", mapper.createArrayNode())));
        assertThat(client.discover(connection(22L, 11L), Duration.ofSeconds(2)).failureCode()).isEqualTo("MCP_HTTP_ERROR");
    }

    @Test
    void templateReadVerifiesExactFrozenTemplateBeforeReadingWithinSameConnectionSession() throws Exception {
        ObjectNode descriptor = templateDescriptor();
        var client = client(capability("resources"), request -> reply(request,
                "resources/templates/list".equals(request.path("method").asText())
                        ? mapper.createObjectNode().set("resourceTemplates", mapper.createArrayNode().add(descriptor))
                        : mapper.createObjectNode().set("contents", mapper.createArrayNode()
                                .add(mapper.createObjectNode().put("uri", "context://guide/hello%20world").put("text", "Template text")))));

        var result = client.readResource(templateCommand(descriptor));

        assertThat(result.isError()).isFalse();
        assertThat(result.contents().get(0).path("text").asText()).isEqualTo("Template text");
        assertThat(mapper.readTree(sent.get(2).body()).path("method").asText()).isEqualTo("resources/templates/list");
        assertThat(mapper.readTree(sent.get(3).body()).path("params").path("uri").asText())
                .isEqualTo("context://guide/hello%20world");
        assertThat(sent).allSatisfy(request -> assertThat(request.uri().getHost()).isEqualTo("mcp.example.com"));
        assertThat(sent.get(3).headers()).containsEntry("Mcp-Session-Id", "context-session");
        assertThat(sent).noneSatisfy(request -> assertThat(request.body()).contains("\"method\":\"resources/list\""));
    }

    @Test
    void missingChangedDuplicateOrUnsupportedTemplatesPreventResourceRead() {
        ObjectNode descriptor = templateDescriptor();
        for (JsonNode descriptors : List.of(mapper.createArrayNode(),
                mapper.createArrayNode().add(descriptor.deepCopy().put("description", "changed")),
                mapper.createArrayNode().add(descriptor).add(descriptor))) {
            sent.clear();
            var client = client(capability("resources"), request -> reply(request,
                    mapper.createObjectNode().set("resourceTemplates", descriptors)));
            var result = client.readResource(templateCommand(descriptor));
            assertThat(result.isError()).isTrue();
            assertThat(result.contents().get(0).path("errorCode").asText()).isEqualTo("MCP_RESOURCE_TEMPLATE_SCHEMA_DRIFT");
            assertThat(sent).noneSatisfy(request -> assertThat(request.body()).contains("resources/read"));
        }
        sent.clear();
        var unsupported = client(capability("resources"), request -> rpcError(request, -32601));
        assertThat(unsupported.readResource(templateCommand(descriptor)).isError()).isTrue();
        assertThat(sent).noneSatisfy(request -> assertThat(request.body()).contains("resources/read"));
    }

    private ObjectNode templateDescriptor() {
        return mapper.createObjectNode().put("uriTemplate", "context://guide/{topic}").put("name", "Guide");
    }

    private AgentMcpResourceReadCommand templateCommand(JsonNode descriptor) {
        return new AgentMcpResourceReadCommand(connection(22L, 11L), scope, identity(scope),
                "context://guide/hello%20world", Duration.ofSeconds(2), "template-read",
                AgentCanonicalJson.sha256Hex(descriptor), "context://guide/{topic}");
    }

    private StreamableHttpAgentMcpClient.HttpTransportResponse rpcError(JsonNode request, int code) {
        ObjectNode envelope = mapper.createObjectNode().put("jsonrpc", "2.0");
        envelope.set("id", request.get("id"));
        envelope.set("error", mapper.createObjectNode().put("code", code).put("message", "provider-secret"));
        return new StreamableHttpAgentMcpClient.HttpTransportResponse(200, "application/json", envelope.toString());
    }

    @Test
    void resourceReadRequiresDeclaredCapabilityBeforeDispatch() {
        var client = client(mapper.createObjectNode(), request -> reply(request,
                mapper.createObjectNode().set("contents", mapper.createArrayNode())));

        var result = client.readResource(resourceCommand());

        assertThat(result.isError()).isTrue();
        assertThat(result.contents().get(0).path("errorCode").asText())
                .isEqualTo("MCP_CAPABILITY_UNSUPPORTED");
        assertThat(sent).noneSatisfy(request -> assertThat(request.body()).contains("resources/read"));
        assertThat(sent.getLast().method()).isEqualTo("DELETE");
    }

    @Test
    void resourceReadRejectsMalformedCapabilityBeforeDispatch() {
        var client = client(mapper.createObjectNode().put("resources", true), request -> reply(request,
                mapper.createObjectNode().set("contents", mapper.createArrayNode())));

        var result = client.readResource(resourceCommand());

        assertThat(result.isError()).isTrue();
        assertThat(result.contents().get(0).path("errorCode").asText())
                .isEqualTo("MCP_CAPABILITY_INVALID");
        assertThat(sent).noneSatisfy(request -> assertThat(request.body()).contains("resources/read"));
    }

    @Test
    void resourceReadRetainsInitializedBoundedRequestAndResponse() throws Exception {
        var client = client(mapper.createObjectNode().set("resources", mapper.createObjectNode()),
                request -> reply(request, mapper.createObjectNode().set("contents", mapper.createArrayNode()
                        .add(mapper.createObjectNode().put("uri", "context://guide")
                                .put("mimeType", "text/plain").put("text", "Approved context")))));

        var result = client.readResource(resourceCommand());

        assertThat(result.isError()).isFalse();
        assertThat(result.contents().get(0).path("text").asText()).isEqualTo("Approved context");
        assertThat(sent).hasSize(4);
        JsonNode body = mapper.readTree(sent.get(2).body());
        assertThat(body.path("method").asText()).isEqualTo("resources/read");
        assertThat(body.path("id").asText()).isEqualTo("resource-read");
        assertThat(body.path("params").path("uri").asText()).isEqualTo("context://guide");
        assertThat(sent.get(2).timeout()).isLessThanOrEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void promptGetSendsExactStringArgumentsWithinInitializedSession() throws Exception {
        Map<String, String> arguments = new LinkedHashMap<>(Map.of("topic", "  Quoted\ncontext  ", "optional", ""));
        var command = promptCommand(arguments, null);
        arguments.put("topic", "mutated");
        var client = client(capability("prompts"), request -> reply(request, promptResponse()));

        var result = client.getPrompt(command);

        assertThat(result.isError()).isFalse();
        assertThat(result.messages().get(0).path("role").asText()).isEqualTo("user");
        assertThat(result.messages().get(0).path("content").path("text").asText()).isEqualTo("Approved prompt");
        assertThat(sent).hasSize(4);
        assertThat(mapper.readTree(sent.getFirst().body()).path("method").asText()).isEqualTo("initialize");
        assertThat(mapper.readTree(sent.get(1).body()).path("method").asText()).isEqualTo("notifications/initialized");
        var request = sent.get(2);
        JsonNode body = mapper.readTree(request.body());
        assertThat(body.path("id").asText()).isEqualTo("prompt-get");
        assertThat(body.path("method").asText()).isEqualTo("prompts/get");
        assertThat(body.path("params").path("name").asText()).isEqualTo("guide");
        assertThat(body.path("params").path("arguments").path("topic").textValue()).isEqualTo("  Quoted\ncontext  ");
        assertThat(body.path("params").path("arguments").path("optional").textValue()).isEmpty();
        assertThat(request.timeout()).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(2));
        assertThat(request.headers()).containsEntry("Mcp-Session-Id", "context-session")
                .containsEntry("Mcp-Protocol-Version", "2025-06-18");
        assertThat(sent.getLast().method()).isEqualTo("DELETE");
        assertThat(command.toString()).doesNotContain("Quoted", "context://");
    }

    @Test
    void promptGetRejectsMissingAndMalformedCapabilitiesWithoutDispatch() {
        for (JsonNode capabilities : List.of(mapper.createObjectNode(),
                mapper.createObjectNode().putNull("prompts"), mapper.createObjectNode().put("prompts", true))) {
            sent.clear();
            var client = client(capabilities, request -> reply(request, promptResponse()));

            var result = client.getPrompt(promptCommand(Map.of(), null));

            assertThat(result.isError()).isTrue();
            assertThat(result.messages().get(0).path("errorCode").asText())
                    .isEqualTo(capabilities.has("prompts") ? "MCP_CAPABILITY_INVALID" : "MCP_CAPABILITY_UNSUPPORTED");
            assertThat(sent).noneSatisfy(request -> assertThat(request.body()).contains("prompts/get"));
        }
    }

    @Test
    void promptGetMapsProviderErrorsWithoutLeakingPayloadOrRetrying() {
        var client = client(capability("prompts"), request -> {
            ObjectNode envelope = mapper.createObjectNode().put("jsonrpc", "2.0");
            envelope.set("id", request.get("id"));
            envelope.set("error", mapper.createObjectNode().put("code", -32602).put("message", "provider-secret"));
            return new StreamableHttpAgentMcpClient.HttpTransportResponse(200, "application/json", envelope.toString());
        });

        var result = client.getPrompt(promptCommand(Map.of(), null));

        assertThat(result.isError()).isTrue();
        assertThat(result.messages().get(0).path("errorCode").asText()).isEqualTo("MCP_JSON_RPC_ERROR");
        assertThat(result.messages().toString()).doesNotContain("provider-secret");
        assertThat(sent.stream().filter(request -> request.body().contains("prompts/get"))).hasSize(1);
    }

    @Test
    void promptGetRejectsMalformedOrOversizedResponse() {
        var malformed = client(capability("prompts"), request -> reply(request,
                mapper.createObjectNode().set("messages", mapper.createObjectNode())));
        var malformedResult = malformed.getPrompt(promptCommand(Map.of(), null));
        assertThat(malformedResult.isError()).isTrue();
        assertThat(malformedResult.messages().get(0).path("errorCode").asText()).isEqualTo("MCP_RESULT_INVALID");

        var oversized = client(capability("prompts"), request -> new StreamableHttpAgentMcpClient.HttpTransportResponse(
                200, "application/json", "x".repeat(StreamableHttpAgentMcpClient.MAX_CONTENT_RESPONSE_BYTES + 1)));
        var oversizedResult = oversized.getPrompt(promptCommand(Map.of(), null));
        assertThat(oversizedResult.isError()).isTrue();
        assertThat(oversizedResult.messages().get(0).path("errorCode").asText()).isEqualTo("MCP_RESPONSE_TOO_LARGE");
    }

    @Test
    void promptSessionExpirationDoesNotReinitializeOrReplayRequest() {
        var client = client(capability("prompts"), request -> new StreamableHttpAgentMcpClient.HttpTransportResponse(
                404, "text/plain", "expired-secret"));

        var result = client.getPrompt(promptCommand(Map.of(), null));

        assertThat(result.isError()).isTrue();
        assertThat(result.messages().get(0).path("errorCode").asText()).isEqualTo("MCP_SESSION_EXPIRED");
        assertThat(sent.stream().filter(request -> request.body().contains("prompts/get"))).hasSize(1);
        assertThat(sent.stream().filter(request -> request.body().contains("\"method\":\"initialize\""))).hasSize(1);
    }

    @Test
    void promptGetComparesFrozenDescriptorBeforeFetchingWithinSameSession() throws Exception {
        ObjectNode descriptor = promptDescriptor();
        var client = client(capability("prompts"), request -> reply(request,
                "prompts/list".equals(request.path("method").asText())
                        ? mapper.createObjectNode().set("prompts", mapper.createArrayNode().add(descriptor))
                        : promptResponse()));

        var result = client.getPrompt(promptCommand(Map.of("topic", "scope"), AgentCanonicalJson.sha256Hex(descriptor)));

        assertThat(result.isError()).isFalse();
        assertThat(sent).hasSize(5);
        assertThat(mapper.readTree(sent.get(2).body()).path("method").asText()).isEqualTo("prompts/list");
        assertThat(mapper.readTree(sent.get(3).body()).path("method").asText()).isEqualTo("prompts/get");
        assertThat(sent.get(2).headers().get("Mcp-Session-Id")).isEqualTo("context-session");
        assertThat(sent.get(3).headers().get("Mcp-Session-Id")).isEqualTo("context-session");
    }

    @Test
    void changedMissingOrDuplicatePromptDescriptorPreventsFetch() {
        ObjectNode descriptor = promptDescriptor();
        for (JsonNode descriptors : List.of(mapper.createArrayNode(),
                mapper.createArrayNode().add(descriptor.deepCopy().put("description", "changed")),
                mapper.createArrayNode().add(descriptor).add(descriptor))) {
            sent.clear();
            var client = client(capability("prompts"), request -> reply(request,
                    mapper.createObjectNode().set("prompts", descriptors)));

            var result = client.getPrompt(promptCommand(Map.of(), AgentCanonicalJson.sha256Hex(descriptor)));

            assertThat(result.isError()).isTrue();
            assertThat(result.messages().get(0).path("errorCode").asText()).isEqualTo("MCP_PROMPT_SCHEMA_DRIFT");
            assertThat(sent).noneSatisfy(request -> assertThat(request.body()).contains("prompts/get"));
        }
    }

    @Test
    void resourceDescriptorMustMatchBeforeReadingAndMissingOrDuplicateUriFails() {
        ObjectNode descriptor = mapper.createObjectNode().put("uri", "context://guide").put("name", "Guide");
        var command = new AgentMcpResourceReadCommand(connection(22L, 11L), scope, identity(scope),
                "context://guide", Duration.ofSeconds(2), "resource-read", AgentCanonicalJson.sha256Hex(descriptor));
        var client = client(capability("resources"), request -> reply(request,
                "resources/list".equals(request.path("method").asText())
                        ? mapper.createObjectNode().set("resources", mapper.createArrayNode().add(descriptor))
                        : mapper.createObjectNode().set("contents", mapper.createArrayNode())));
        assertThat(client.readResource(command).isError()).isFalse();
        assertThat(sent).hasSize(5);

        for (JsonNode descriptors : List.of(mapper.createArrayNode(),
                mapper.createArrayNode().add(descriptor.deepCopy().put("name", "Changed")),
                mapper.createArrayNode().add(descriptor).add(descriptor))) {
            sent.clear();
            var drifted = client(capability("resources"), request -> reply(request,
                    mapper.createObjectNode().set("resources", descriptors)));
            var result = drifted.readResource(command);
            assertThat(result.isError()).isTrue();
            assertThat(result.contents().get(0).path("errorCode").asText()).isEqualTo("MCP_RESOURCE_SCHEMA_DRIFT");
            assertThat(sent).noneSatisfy(request -> assertThat(request.body()).contains("resources/read"));
        }
    }

    @Test
    void promptCommandRejectsMismatchedAppTenantOrIdentityBeforeNetwork() {
        for (AgentRuntimeScope mismatched : List.of(new AgentRuntimeScope(11L, 23L), new AgentRuntimeScope(12L, 22L))) {
            assertThatThrownBy(() -> new AgentMcpPromptGetCommand(connection(22L, 11L), mismatched,
                    identity(mismatched), "guide", Map.of(), Duration.ofSeconds(2), "prompt-get"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("scope");
            assertThatThrownBy(() -> new AgentMcpPromptGetCommand(connection(22L, 11L), scope,
                    identity(mismatched), "guide", Map.of(), Duration.ofSeconds(2), "prompt-get"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("scope");
        }
        assertThat(sent).isEmpty();
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void promptCommandRejectsNonStringArgumentsAndInvalidDigest() {
        Map invalid = Map.of("topic", 42);
        assertThatThrownBy(() -> promptCommand(invalid, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("string");
        assertThatThrownBy(() -> promptCommand(Map.of(" ", "scope"), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> promptCommand(Map.of(), "invalid"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("expectedDescriptorDigest");
    }

    @Test
    void promptResultProtectsReturnedMessagesFromMutation() {
        var messages = mapper.createArrayNode().add(mapper.createObjectNode().put("role", "user"));
        var result = AgentMcpPromptGetResult.succeeded(messages, false);
        messages.removeAll();
        ((ObjectNode) result.messages().get(0)).put("role", "system");
        assertThat(result.messages().get(0).path("role").asText()).isEqualTo("user");
        assertThatThrownBy(() -> AgentMcpPromptGetResult.succeeded(mapper.createObjectNode(), false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private ObjectNode capability(String name) {
        return mapper.createObjectNode().set(name, mapper.createObjectNode());
    }

    private ObjectNode promptResponse() {
        return mapper.createObjectNode().set("messages", mapper.createArrayNode().add(mapper.createObjectNode()
                .put("role", "user").set("content", mapper.createObjectNode().put("type", "text").put("text", "Approved prompt"))));
    }

    private ObjectNode promptDescriptor() {
        return mapper.createObjectNode().put("name", "guide").put("description", "Approved descriptor")
                .set("arguments", mapper.createArrayNode().add(mapper.createObjectNode().put("name", "topic").put("required", true)));
    }

    private AgentMcpPromptGetCommand promptCommand(Map<String, String> arguments, String digest) {
        return new AgentMcpPromptGetCommand(connection(22L, 11L), scope, identity(scope), "guide", arguments,
                Duration.ofSeconds(2), "prompt-get", digest);
    }

    private StreamableHttpAgentMcpClient client(JsonNode capabilities,
            Function<JsonNode, StreamableHttpAgentMcpClient.HttpTransportResponse> responder) {
        return new StreamableHttpAgentMcpClient(mapper, request -> {
            sent.add(request);
            if ("DELETE".equals(request.method())) {
                return new StreamableHttpAgentMcpClient.HttpTransportResponse(204, null, "");
            }
            try {
                JsonNode body = mapper.readTree(request.body());
                if ("initialize".equals(body.path("method").asText())) {
                    ObjectNode result = mapper.createObjectNode().put("protocolVersion", "2025-06-18");
                    result.set("capabilities", capabilities);
                    return new StreamableHttpAgentMcpClient.HttpTransportResponse(200, "application/json",
                            reply(body, result).body(), "context-session");
                }
                if ("notifications/initialized".equals(body.path("method").asText())) {
                    return new StreamableHttpAgentMcpClient.HttpTransportResponse(202, null, "");
                }
                return responder.apply(body);
            } catch (tools.jackson.core.JacksonException exception) {
                throw new AssertionError(exception);
            }
        }, new UnauthenticatedAgentMcpCredentials(),
                new AgentMcpNetworkPolicy(Set.of(), host -> new InetAddress[] {
                        InetAddress.getByAddress(new byte[] {8, 8, 8, 8})}));
    }

    private StreamableHttpAgentMcpClient.HttpTransportResponse reply(JsonNode request, JsonNode result) {
        ObjectNode envelope = mapper.createObjectNode().put("jsonrpc", "2.0");
        envelope.set("id", request.get("id"));
        envelope.set("result", result);
        return new StreamableHttpAgentMcpClient.HttpTransportResponse(200, "application/json", envelope.toString());
    }

    private AgentMcpResourceReadCommand resourceCommand() {
        return new AgentMcpResourceReadCommand(connection(22L, 11L), scope, identity(scope), "context://guide",
                Duration.ofSeconds(2), "resource-read");
    }

    private AgentRunIdentitySnapshot identity(AgentRuntimeScope runtimeScope) {
        return new AgentRunIdentitySnapshot(runtimeScope.sourceAppId(), "context", "Context", 1L,
                runtimeScope.tenantId(), PrincipalType.SYS_USER, 501L, AuthenticationMethod.BEARER,
                601L, "context-trace", "a".repeat(64), "b".repeat(64), "c".repeat(64), "d".repeat(64));
    }

    private AgentMcpConnection connection(Long appId, Long tenantId) {
        return AgentMcpConnection.create(1L, MetadataOwner.tenant(appId, tenantId), "context", "Context", null,
                AgentMcpTransport.STREAMABLE_HTTP, "https://mcp.example.com/mcp",
                mapper.createObjectNode(), PrincipalType.SYS_USER, 501L, Instant.parse("2026-09-30T00:00:00Z"));
    }
}
