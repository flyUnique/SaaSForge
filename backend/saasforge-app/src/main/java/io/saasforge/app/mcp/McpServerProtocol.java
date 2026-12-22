package io.saasforge.app.mcp;

import io.saasforge.security.SecurityContext;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import io.modelcontextprotocol.spec.ProtocolVersions;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class McpServerProtocol implements McpStatelessServerTransport {

    private static final Duration DEADLINE = Duration.ofSeconds(10);
    private static final List<String> PROTOCOL_VERSIONS = List.of(
            ProtocolVersions.MCP_2025_06_18, ProtocolVersions.MCP_2025_11_25);
    private static final Set<String> METHODS = Set.of(McpSchema.METHOD_INITIALIZE, McpSchema.METHOD_PING,
            McpSchema.METHOD_TOOLS_LIST, McpSchema.METHOD_TOOLS_CALL);

    private final JsonMapper mapper;
    private final McpToolRegistry registry;
    private McpStatelessServerHandler handler;

    McpServerProtocol(McpToolRegistry registry, JsonMapper applicationMapper) {
        this.registry = registry;
        this.mapper = applicationMapper.rebuild().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
        McpServer.sync(this)
                .serverInfo("saasforge", "1")
                .jsonMapper(new JacksonMcpJsonMapper(mapper))
                .jsonSchemaValidator(safeSchemaValidator())
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .tools(registry.specifications())
                .addToolFilter((context, tool) -> registry.allows(context, tool.name()))
                .build();
    }

    @Override
    public List<String> protocolVersions() {
        return PROTOCOL_VERSIONS;
    }

    @Override
    public void setMcpHandler(McpStatelessServerHandler handler) {
        this.handler = handler;
    }

    @Override
    public Mono<Void> closeGracefully() {
        return Mono.empty();
    }

    Reply exchange(byte[] body, SecurityContext caller, ServerIdentity server) {
        JsonNode message;
        try {
            message = mapper.readTree(body);
        } catch (JacksonException invalidJson) {
            return invalid(ErrorCodes.PARSE_ERROR, "Invalid JSON");
        }
        if (message == null || message.isMissingNode()) {
            return invalid(ErrorCodes.PARSE_ERROR, "Invalid JSON");
        }
        JsonNode version = message.path("jsonrpc");
        JsonNode method = message.path("method");
        JsonNode id = message.get("id");
        JsonNode params = message.get("params");
        if (!message.isObject() || !version.isString() || !"2.0".equals(version.asText())
                || !method.isString() || method.asText().isBlank()
                || message.has("result") || message.has("error")
                || id != null && !id.isString() && !(id.isIntegralNumber() && id.canConvertToLong())
                || params != null && !params.isObject()) {
            return invalid(ErrorCodes.INVALID_REQUEST, "Invalid request");
        }
        McpTransportContext context = McpToolRegistry.transportContext(caller, server.toolNames());
        String methodName = method.asText();
        if (id == null) {
            if (!methodName.startsWith("notifications/")) {
                return invalid(ErrorCodes.INVALID_REQUEST, "Invalid notification");
            }
            if (McpSchema.METHOD_NOTIFICATION_INITIALIZED.equals(methodName)) {
                handler.handleNotification(context, new McpSchema.JSONRPCNotification(methodName)).block(DEADLINE);
            }
            return new Reply(202, null);
        }

        Object requestId = id.isString() ? id.asText() : id.longValue();
        if (!METHODS.contains(methodName)) {
            return error(requestId, ErrorCodes.METHOD_NOT_FOUND, "Method not found");
        }
        if (McpSchema.METHOD_INITIALIZE.equals(methodName) && (params == null
                || !params.path("protocolVersion").isString() || !params.path("capabilities").isObject()
                || !params.path("clientInfo").path("name").isString()
                || !params.path("clientInfo").path("version").isString())) {
            return error(requestId, ErrorCodes.INVALID_PARAMS, "Invalid initialization parameters");
        }

        try {
            if (McpSchema.METHOD_TOOLS_CALL.equals(methodName)) {
                JsonNode name = params == null ? null : params.get("name");
                if (name == null || !name.isString() || !registry.allows(context, name.asText())) {
                    return error(requestId, ErrorCodes.INVALID_PARAMS, "Tool unavailable");
                }
                if (params.has("arguments") && !params.path("arguments").isObject()) {
                    return error(requestId, ErrorCodes.INVALID_PARAMS, "Invalid tool arguments");
                }
            }
            Object rawParams = params == null ? null : mapper.treeToValue(params, Map.class);
            var response = handler.handleRequest(context, new McpSchema.JSONRPCRequest(methodName, requestId, rawParams))
                    .block(DEADLINE);
            if (response == null || response.error() != null
                    && response.error().code() == ErrorCodes.INTERNAL_ERROR) {
                return error(requestId, ErrorCodes.INTERNAL_ERROR, "Internal error");
            }
            if (response.result() instanceof McpSchema.InitializeResult initialized) {
                var implementation = new McpSchema.Implementation(server.code(), server.title(), initialized.serverInfo().version());
                response = McpSchema.JSONRPCResponse.result(response.id(), new McpSchema.InitializeResult(
                        initialized.protocolVersion(), initialized.capabilities(), implementation, initialized.instructions(), initialized.meta()));
            }
            return encode(200, response);
        } catch (IllegalArgumentException invalidParams) {
            return error(requestId, ErrorCodes.INVALID_PARAMS, "Invalid parameters");
        } catch (RuntimeException failure) {
            return error(requestId, ErrorCodes.INTERNAL_ERROR, "Internal error");
        }
    }

    private static JsonSchemaValidator safeSchemaValidator() {
        JsonSchemaValidator delegate = McpJsonDefaults.getSchemaValidator();
        return new JsonSchemaValidator() {
            @Override
            public ValidationResponse validate(Map<String, Object> schema, Object value) {
                var result = delegate.validate(schema, value);
                return result.valid() ? result : ValidationResponse.asInvalid("Value does not match the tool schema");
            }

            @Override
            public ValidationResponse validateSchema(Map<String, Object> schema) {
                return delegate.validateSchema(schema);
            }
        };
    }

    private Reply invalid(int code, String message) {
        return encode(400, mapper.createObjectNode().put("jsonrpc", "2.0").putNull("id")
                .set("error", mapper.createObjectNode().put("code", code).put("message", message)));
    }

    private Reply error(Object id, int code, String message) {
        return encode(200, McpSchema.JSONRPCResponse.error(id, new McpSchema.JSONRPCResponse.JSONRPCError(code, message)));
    }

    private Reply encode(int status, Object value) {
        return new Reply(status, mapper.writeValueAsBytes(value));
    }

    record Reply(int status, byte[] body) { }

    record ServerIdentity(String code, String title, Set<String> toolNames) { }
}
