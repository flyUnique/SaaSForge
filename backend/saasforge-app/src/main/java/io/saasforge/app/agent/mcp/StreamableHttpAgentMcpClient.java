package io.saasforge.app.agent.mcp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpCredentialResolver;
import io.saasforge.agent.port.mcp.AgentMcpDiscoveryResult;
import io.saasforge.agent.port.mcp.AgentMcpExecution;
import io.saasforge.agent.port.mcp.AgentMcpPromptGetCommand;
import io.saasforge.agent.port.mcp.AgentMcpPromptGetResult;
import io.saasforge.agent.port.mcp.AgentMcpResourceReadCommand;
import io.saasforge.agent.port.mcp.AgentMcpResourceReadResult;
import io.saasforge.agent.port.mcp.AgentMcpToolCallCommand;
import io.saasforge.agent.port.mcp.AgentMcpToolCallResult;
import io.saasforge.agent.port.mcp.AgentMcpToolCallResult.LocalDenial;

import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;

/** MCP 2025-06-18 Streamable HTTP; one initialized session per bounded operation, never replay side effects. */
public class StreamableHttpAgentMcpClient implements AgentMcpClient {
    public static final String PROTOCOL_VERSION = "2025-06-18";
    public static final int MAX_RESPONSE_BYTES = 524_288;
    public static final int MAX_CONTENT_RESPONSE_BYTES = 2 * 1024 * 1024;
    private final ObjectMapper mapper;
    private final JsonRpcHttpTransport transport;
    private final AgentMcpCredentialResolver credentials;
    private final AgentMcpNetworkPolicy network;

    public StreamableHttpAgentMcpClient(ObjectMapper mapper, JsonRpcHttpTransport transport,
                                      AgentMcpCredentialResolver credentials, AgentMcpNetworkPolicy network) {
        this.mapper = Objects.requireNonNull(mapper);
        this.transport = Objects.requireNonNull(transport);
        this.credentials = Objects.requireNonNull(credentials);
        this.network = Objects.requireNonNull(network);
    }

    @Override
    public String unavailableReason(AgentMcpConnection connection) {
        if (connection.status() != AgentMcpConnectionStatus.ACTIVE) {
            return "MCP_CONNECTION_DISABLED";
        }
        try {
            credentials.credentialRevision(connection);
            AgentMcpNetworkPolicy.validateConfiguration(connection);
            return null;
        } catch (AgentMcpClientException exception) {
            return exception.getMessage();
        }
    }

    @Override
    public String credentialRevision(AgentMcpConnection connection) {
        return credentials.credentialRevision(connection);
    }

    @Override
    public boolean credentialsMatch(AgentMcpConnection connection, String expectedRevision) {
        try {
            return AgentMcpClient.super.credentialsMatch(connection, expectedRevision);
        } catch (AgentMcpClientException unavailable) {
            return false;
        }
    }

    @Override
    public void requireDiscoveryAuthority(AgentMcpConnection connection, AgentMcpExecution.Discovery discovery) {
        credentials.requireDiscoveryAuthority(connection, discovery);
    }

    @Override
    public AgentMcpToolCallResult callTool(AgentMcpToolCallCommand command) {
        if (!command.connection().scope().appId().equals(command.context().appId())
                || !command.connection().scope().tenantId().equals(command.context().tenantId())) {
            return toolError("MCP_SCOPE_MISMATCH", false, null);
        }
        if (command.execution() != null && !matchesToolProof(command)) {
            return toolError(LocalDenial.MCP_CREDENTIAL_AUTHORITY_DENIED.name(), false, LocalDenial.MCP_CREDENTIAL_AUTHORITY_DENIED);
        }
        AtomicBoolean dispatched = new AtomicBoolean();
        try (Session session = initialize(command.connection(), command.timeout(), command.execution())) {
            if (command.expectedToolSchemaDigest() != null) {
                JsonNode currentTool = io.saasforge.agent.application.mcp.AgentMcpToolSchemas.tool(
                        session.list("tools"), command.toolName());
                if (!command.expectedToolSchemaDigest().equals(
                        io.saasforge.agent.application.mcp.AgentMcpToolSchemas.toolSchemaDigest(currentTool))) {
                    throw new AgentMcpClientException("MCP_TOOL_SCHEMA_DRIFT");
                }
            }
            ObjectNode params = mapper.createObjectNode().put("name", command.toolName());
            params.set("arguments", command.arguments());
            JsonNode result = session.call("tools/call", params, command.idempotencyKey(), () -> dispatched.set(true));
            return AgentMcpToolCallResult.succeeded(
                    array(result, "content"),
                    result.has("structuredContent")
                            ? result.get("structuredContent")
                            : mapper.createObjectNode(),
                    result.path("isError").asBoolean(false));
        } catch (RuntimeException exception) {
            boolean sent = dispatched.get();
            return toolError(safeCode(exception), sent, sent ? null : localDenial(exception));
        }
    }

    private static boolean matchesToolProof(AgentMcpToolCallCommand command) {
        var proof = command.execution().command();
        try {
            var specification = io.saasforge.agent.core.capability.AgentCapabilitySpecification.from(proof.capabilityVersion());
            var binding = io.saasforge.agent.application.mcp.AgentMcpCapabilitySchemas.binding(specification);
            return binding.connectionId().equals(command.connection().id())
                    && binding.connectionVersionNo() == command.connection().versionNo()
                    && binding.toolName().equals(command.toolName())
                    && binding.toolSchemaDigest().equals(command.expectedToolSchemaDigest())
                    && proof.context().equals(command.context())
                    && proof.proposedArguments().equals(command.arguments())
                    && proof.idempotencyKey().equals(command.idempotencyKey());
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    @Override
    public AgentMcpResourceReadResult readResource(AgentMcpResourceReadCommand command) {
        try {
            if (command.execution() != null && !command.execution().matches(command)) {
                throw new AgentMcpClientException("MCP_CREDENTIAL_AUTHORITY_DENIED");
            }
            return readResourceSession(command);
        } catch (RuntimeException exception) {
            return AgentMcpResourceReadResult.succeeded(
                    mapper.createArrayNode().add(mapper.createObjectNode()
                            .put("type", "text")
                            .put("text", "MCP resource read failed")
                            .put("errorCode", safeCode(exception))),
                    true);
        }
    }

    private AgentMcpResourceReadResult readResourceSession(AgentMcpResourceReadCommand command) {
        try (Session session = initialize(command.connection(), command.timeout(), command.execution())) {
            session.requireCapability("resources");
            if (command.expectedTemplate() == null) {
                session.verifyDescriptor("resources", "uri", command.uri(), command.expectedDescriptorDigest(),
                        "MCP_RESOURCE_SCHEMA_DRIFT");
            } else {
                session.verifyDescriptor(session.listResourceTemplates(), "uriTemplate", command.expectedTemplate(),
                        command.expectedDescriptorDigest(), "MCP_RESOURCE_TEMPLATE_SCHEMA_DRIFT");
            }
            JsonNode result =
                    session.call(
                            "resources/read",
                            mapper.createObjectNode().put("uri", command.uri()),
                            command.idempotencyKey());
            return AgentMcpResourceReadResult.succeeded(array(result, "contents"), false);
        }
    }

    @Override
    public AgentMcpPromptGetResult getPrompt(AgentMcpPromptGetCommand command) {
        try {
            if (command.execution() != null && !command.execution().matches(command)) {
                throw new AgentMcpClientException("MCP_CREDENTIAL_AUTHORITY_DENIED");
            }
            return getPromptSession(command);
        } catch (RuntimeException exception) {
            return AgentMcpPromptGetResult.succeeded(
                    mapper.createArrayNode().add(mapper.createObjectNode()
                            .put("type", "text")
                            .put("text", "MCP prompt get failed")
                            .put("errorCode", safeCode(exception))),
                    true);
        }
    }

    private AgentMcpPromptGetResult getPromptSession(AgentMcpPromptGetCommand command) {
        try (Session session = initialize(command.connection(), command.timeout(), command.execution())) {
            session.requireCapability("prompts");
            session.verifyDescriptor("prompts", "name", command.name(), command.expectedDescriptorDigest(),
                    "MCP_PROMPT_SCHEMA_DRIFT");
            ObjectNode params = mapper.createObjectNode().put("name", command.name());
            ObjectNode arguments = mapper.createObjectNode();
            command.arguments().forEach(arguments::put);
            params.set("arguments", arguments);
            JsonNode result = session.call("prompts/get", params, command.idempotencyKey());
            return AgentMcpPromptGetResult.succeeded(array(result, "messages"), false);
        }
    }

    @Override
    public AgentMcpDiscoveryResult discover(AgentMcpConnection connection, Duration timeout) {
        return discover(connection, timeout, null);
    }

    @Override
    public AgentMcpDiscoveryResult discover(AgentMcpConnection connection, Duration timeout, AgentMcpExecution execution) {
        try (Session session = initialize(connection, timeout, execution)) {
            return new AgentMcpDiscoveryResult(session.list("tools"), session.list("resources"),
                    session.list("prompts"), session.listResourceTemplates(), null);
        } catch (RuntimeException exception) {
            return new AgentMcpDiscoveryResult(mapper.createArrayNode(), mapper.createArrayNode(),
                    mapper.createArrayNode(), safeCode(exception));
        }
    }

    private Session initialize(AgentMcpConnection connection, Duration timeout, AgentMcpExecution execution) {
        String unavailable = unavailableReason(connection);
        if (unavailable != null) {
            throw new AgentMcpClientException(unavailable);
        }
        long deadline = System.nanoTime() + Math.min(timeout.toNanos(), Duration.ofMinutes(2).toNanos());
        var credentialSession = credentials.admit(connection, execution, remaining(deadline));
        var addresses = network.approve(connection, remaining(deadline));
        Session session = new Session(URI.create(connection.endpointUri()), addresses, deadline, credentialSession);
        ObjectNode params = mapper.createObjectNode().put("protocolVersion", PROTOCOL_VERSION);
        params.set("capabilities", mapper.createObjectNode());
        params.set(
                "clientInfo",
                mapper.createObjectNode().put("name", "saasforge-agent").put("version", "1"));
        try {
            JsonNode result = session.call("initialize", params, UUID.randomUUID().toString());
            if (!PROTOCOL_VERSION.equals(result.path("protocolVersion").asText())) {
                throw new AgentMcpClientException("MCP_PROTOCOL_VERSION_UNSUPPORTED");
            }
            session.capabilities = result.path("capabilities");
            if (!session.capabilities.isObject()) {
                throw new AgentMcpClientException("MCP_INITIALIZE_INVALID");
            }
            session.headers.put("Mcp-Protocol-Version", PROTOCOL_VERSION);
            session.notifyInitialized();
            return session;
        } catch (RuntimeException exception) {
            session.close();
            throw exception;
        }
    }

    private static Duration remaining(long deadline) {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) throw new AgentMcpClientException("MCP_DEADLINE_EXCEEDED");
        return Duration.ofNanos(nanos);
    }

    private final class Session implements AutoCloseable {
        private final URI uri;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private final AgentMcpCredentialResolver.Session credentials;
        private final List<InetAddress> addresses;
        private final long deadline;
        private JsonNode capabilities;

        private Session(URI uri, List<InetAddress> addresses, long deadline, AgentMcpCredentialResolver.Session credentials) {
            this.uri = uri;
            this.credentials = credentials;
            headers.put("Content-Type", "application/json");
            headers.put("Accept", "application/json, text/event-stream");
            this.addresses = addresses;
            this.deadline = deadline;
        }

        private JsonNode call(String method, JsonNode params, String id) {
            return call(method, params, id, () -> { });
        }

        private JsonNode call(String method, JsonNode params, String id, Runnable onWire) {
            ObjectNode request =
                    mapper.createObjectNode()
                            .put("jsonrpc", "2.0")
                            .put("id", id)
                            .put("method", method);
            request.set("params", params);
            // Content reads allow for base64 expansion of the separately enforced decoded attachment budget.
            int maxResponseBytes = switch (method) {
                case "resources/read", "prompts/get" -> MAX_CONTENT_RESPONSE_BYTES;
                default -> MAX_RESPONSE_BYTES;
            };
            return send("POST", request.toString(), maxResponseBytes, onWire, (response, secrets) -> {
                if ("initialize".equals(method) && response.sessionId() != null) {
                    if (!response.sessionId().matches("[\\x21-\\x7E]{1,256}") || secrets.contains(response.sessionId())) {
                        throw new AgentMcpClientException("MCP_SESSION_INVALID");
                    }
                    headers.put("Mcp-Session-Id", response.sessionId());
                }
                JsonNode envelope = responseEnvelope(response, id);
                if (envelope.has("error")) {
                    JsonNode code = envelope.path("error").path("code");
                    Integer rpcCode = code.isIntegralNumber() && code.canConvertToInt() ? code.intValue() : null;
                    throw new AgentMcpClientException("MCP_JSON_RPC_ERROR", rpcCode);
                }
                if (!envelope.path("result").isObject()) {
                    throw new AgentMcpClientException("MCP_RESULT_MISSING");
                }
                return secrets.filterResult(method, envelope.get("result"));
            });
        }

        private ArrayNode list(String kind) {
            return list(kind, kind + "/list", kind, false);
        }

        private ArrayNode listResourceTemplates() {
            return list("resources", "resources/templates/list", "resourceTemplates", true);
        }

        private ArrayNode list(String capability, String method, String resultField, boolean optionalMethod) {
            ArrayNode all = mapper.createArrayNode();
            if (!capabilities.has(capability)) {
                return all;
            }
            requireCapability(capability);
            Set<String> seen = new HashSet<>();
            String cursor = null;
            for (int page = 0; page < 100; page++) {
                ObjectNode params = mapper.createObjectNode();
                if (cursor != null) {
                    params.put("cursor", cursor);
                }
                JsonNode result;
                try {
                    result = call(method, params, UUID.randomUUID().toString());
                } catch (AgentMcpClientException exception) {
                    // Some resource servers predate template listing. Only a first-page method-not-found
                    // means an empty directory; transport, authorization and subsequent-page errors fail.
                    if (optionalMethod && page == 0 && Integer.valueOf(-32601).equals(exception.jsonRpcCode())) {
                        return all;
                    }
                    throw exception;
                }
                all.addAll(array(result, resultField));
                if (all.toString().getBytes(StandardCharsets.UTF_8).length > 131_072) {
                    throw new AgentMcpClientException("MCP_DISCOVERY_TOO_LARGE");
                }
                JsonNode next = result.get("nextCursor");
                if (next == null || next.isNull()) {
                    return all;
                }
                if (!next.isTextual() || next.asText().isBlank() || !seen.add(next.asText())) {
                    throw new AgentMcpClientException("MCP_PAGINATION_INVALID");
                }
                cursor = next.asText();
            }
            throw new AgentMcpClientException("MCP_PAGINATION_LIMIT");
        }

        private void requireCapability(String kind) {
            if (!capabilities.has(kind)) {
                throw new AgentMcpClientException("MCP_CAPABILITY_UNSUPPORTED");
            }
            if (!capabilities.path(kind).isObject()) {
                throw new AgentMcpClientException("MCP_CAPABILITY_INVALID");
            }
        }

        private void verifyDescriptor(String kind, String identityField, String identity,
                String expectedDigest, String driftCode) {
            if (expectedDigest == null) {
                return;
            }
            verifyDescriptor(list(kind), identityField, identity, expectedDigest, driftCode);
        }

        private void verifyDescriptor(JsonNode descriptors, String identityField, String identity,
                String expectedDigest, String driftCode) {
            JsonNode selected = null;
            for (JsonNode descriptor : descriptors) {
                JsonNode descriptorIdentity = descriptor.path(identityField);
                if (descriptor.isObject() && descriptorIdentity.isTextual()
                        && identity.equals(descriptorIdentity.textValue())) {
                    if (selected != null) {
                        throw new AgentMcpClientException(driftCode);
                    }
                    selected = descriptor;
                }
            }
            if (selected == null || !expectedDigest.equals(AgentCanonicalJson.sha256Hex(selected))) {
                throw new AgentMcpClientException(driftCode);
            }
        }

        private void notifyInitialized() {
            send("POST", mapper.createObjectNode().put("jsonrpc", "2.0")
                    .put("method", "notifications/initialized").toString());
        }

        private void send(String method, String body) {
            send(method, body, MAX_RESPONSE_BYTES, () -> { }, (response, secrets) -> null);
        }

        private <T> T send(String method, String body, int maxResponseBytes, Runnable onWire,
                BiFunction<HttpTransportResponse, AgentMcpResponseSecrets, T> receive) {
            return credentials.dispatch(remaining(deadline), (authentication, permitTime) -> {
                long wireDeadline = Math.min(deadline, System.nanoTime() + permitTime.toNanos());
                Map<String, String> wireHeaders = new LinkedHashMap<>(headers);
                wireHeaders.putAll(authentication);
                var request = new HttpTransportRequest(uri, wireHeaders, body, remaining(wireDeadline),
                        addresses, method, maxResponseBytes, credentials, wireDeadline);
                onWire.run();
                var response = transport.post(request);
                remaining(wireDeadline);
                if (response.statusCode() == 404 && headers.containsKey("Mcp-Session-Id")) {
                    throw new AgentMcpClientException("MCP_SESSION_EXPIRED");
                }
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new AgentMcpClientException(response.statusCode() >= 300 && response.statusCode() < 400
                            ? "MCP_REDIRECT_DENIED" : "MCP_HTTP_ERROR");
                }
                if (response.body().getBytes(StandardCharsets.UTF_8).length > maxResponseBytes) {
                    throw new AgentMcpClientException("MCP_RESPONSE_TOO_LARGE");
                }
                return receive.apply(response, new AgentMcpResponseSecrets(authentication));
            });
        }

        @Override
        public void close() {
            if (headers.containsKey("Mcp-Session-Id") && deadline > System.nanoTime()) {
                try {
                    send("DELETE", "");
                } catch (RuntimeException ignored) {
                    // Best effort; session deletion errors do not replay a completed operation.
                }
            }
            headers.clear();
        }
    }

    private JsonNode responseEnvelope(HttpTransportResponse response, String id) {
        if (response.contentType() != null && response.contentType().toLowerCase(java.util.Locale.ROOT)
                .contains("text/event-stream")) {
            for (String event : response.body().replace("\r\n", "\n").split("\n\n")) {
                String data =
                        event.lines()
                                .filter(line -> line.startsWith("data:"))
                                .map(line -> line.substring(5).stripLeading())
                                .collect(java.util.stream.Collectors.joining("\n"));
                if (data.isBlank()) {
                    continue;
                }
                JsonNode envelope = parse(data);
                if (matches(envelope, id)) {
                    return envelope;
                }
            }
            throw new AgentMcpClientException("MCP_RESPONSE_ID_MISMATCH");
        }
        if (response.contentType() == null || !response.contentType().toLowerCase(java.util.Locale.ROOT)
                .contains("application/json")) {
            throw new AgentMcpClientException("MCP_CONTENT_TYPE_INVALID");
        }
        JsonNode envelope = parse(response.body());
        if (!matches(envelope, id)) {
            throw new AgentMcpClientException("MCP_RESPONSE_ID_MISMATCH");
        }
        return envelope;
    }

    private boolean matches(JsonNode node, String id) {
        return "2.0".equals(node.path("jsonrpc").asText()) && node.path("id").isTextual()
                && id.equals(node.path("id").asText()) && !node.has("method")
                && (node.has("result") ^ node.has("error"));
    }

    private JsonNode parse(String text) {
        try {
            return mapper.readTree(text);
        } catch (tools.jackson.core.JacksonException exception) {
            throw new AgentMcpClientException("MCP_RESPONSE_INVALID");
        }
    }

    private ArrayNode array(JsonNode node, String name) {
        if (!node.path(name).isArray()) {
            throw new AgentMcpClientException("MCP_RESULT_INVALID");
        }
        return (ArrayNode) node.get(name).deepCopy();
    }

    private AgentMcpToolCallResult toolError(String code, boolean outcomeUnknown, LocalDenial localDenial) {
        return new AgentMcpToolCallResult(
                mapper.createArrayNode()
                        .add(
                                mapper.createObjectNode()
                                        .put("type", "text")
                                        .put("text", "MCP tool call failed")),
                mapper.createObjectNode()
                        .put("errorCode", code)
                        .put("safeMessage", "MCP tool call failed"),
                true, outcomeUnknown, localDenial);
    }

    private static LocalDenial localDenial(RuntimeException exception) {
        if (!(exception instanceof AgentMcpClientException)) return null;
        return switch (exception.getMessage()) {
            case "MCP_CREDENTIAL_AUTHORITY_DENIED" -> LocalDenial.MCP_CREDENTIAL_AUTHORITY_DENIED;
            case "MCP_CREDENTIAL_UNAVAILABLE" -> LocalDenial.MCP_CREDENTIAL_UNAVAILABLE;
            case "MCP_TOOL_SCHEMA_DRIFT" -> LocalDenial.MCP_TOOL_SCHEMA_DRIFT;
            case "MCP_DEADLINE_EXCEEDED" -> LocalDenial.MCP_DEADLINE_EXCEEDED;
            default -> null;
        };
    }

    private String safeCode(RuntimeException exception) {
        return exception instanceof AgentMcpClientException
                ? exception.getMessage()
                : "MCP_CLIENT_ERROR";
    }

    public record HttpTransportRequest(URI uri, Map<String, String> headers, String body, Duration timeout,
                                       List<InetAddress> approvedAddresses, String method, int maxResponseBytes,
                                       AgentMcpCredentialResolver.Session serverReplyCredentials, long deadlineNanos) {
        public HttpTransportRequest {
            headers = Map.copyOf(headers);
            approvedAddresses = List.copyOf(approvedAddresses);
            if (maxResponseBytes <= 0 || maxResponseBytes > MAX_CONTENT_RESPONSE_BYTES) {
                throw new IllegalArgumentException("invalid MCP response byte limit");
            }
        }
        public HttpTransportRequest(URI uri, Map<String, String> headers, String body, Duration timeout,
                List<InetAddress> approvedAddresses, String method) {
            this(uri, headers, body, timeout, approvedAddresses, method, MAX_RESPONSE_BYTES);
        }
        public HttpTransportRequest(URI uri, Map<String, String> headers, String body, Duration timeout,
                List<InetAddress> approvedAddresses, String method, int maxResponseBytes) {
            this(uri, headers, body, timeout, approvedAddresses, method, maxResponseBytes, null);
        }

        public HttpTransportRequest(URI uri, Map<String, String> headers, String body, Duration timeout,
                List<InetAddress> approvedAddresses, String method, int maxResponseBytes,
                AgentMcpCredentialResolver.Session serverReplyCredentials) {
            this(uri, headers, body, timeout, approvedAddresses, method, maxResponseBytes, serverReplyCredentials,
                    System.nanoTime() + timeout.toNanos());
        }

        @Override public String toString() { return "HttpTransportRequest[method=" + method + "]"; }
    }

    public record HttpTransportResponse(int statusCode, String contentType, String body, String sessionId) {
        public HttpTransportResponse(int statusCode, String contentType, String body) {
            this(statusCode, contentType, body, null);
        }
        public HttpTransportResponse { body = body == null ? "" : body; }
        @Override public String toString() {
            return "HttpTransportResponse[statusCode=" + statusCode + "]";
        }
    }

    public interface JsonRpcHttpTransport {
        HttpTransportResponse post(HttpTransportRequest request);
    }
}
