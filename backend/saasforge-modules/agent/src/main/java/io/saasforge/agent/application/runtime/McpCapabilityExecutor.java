package io.saasforge.agent.application.runtime;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpToolCallCommand;
import io.saasforge.agent.port.mcp.AgentMcpExecution;
import io.saasforge.agent.port.mcp.AgentMcpToolCallResult;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.port.runtime.CapabilityResults;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Objects;

public final class McpCapabilityExecutor implements CapabilityExecutor {

    public static final String CONFIG_EXTENSION = "x-saasforge-mcp";
    public static final String RESULT_SCHEMA_VERSION = "saasforge-agent-mcp-tool-result-v1";
    public static final String CONFIG_INVALID = "AGENT_MCP_CAPABILITY_CONFIG_INVALID";
    public static final String CONNECTION_UNAVAILABLE = "AGENT_MCP_CONNECTION_UNAVAILABLE";
    public static final String CONNECTION_DISABLED = "AGENT_MCP_CONNECTION_DISABLED";

    private final AgentMcpConnectionRepository connections;
    private final AgentMcpClient client;
    private final ObjectMapper objectMapper;

    public McpCapabilityExecutor(
            AgentMcpConnectionRepository connections,
            AgentMcpClient client,
            ObjectMapper objectMapper
    ) {
        this.connections = Objects.requireNonNull(connections, "connections must not be null");
        this.client = Objects.requireNonNull(client, "client must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public AgentCapabilityExecutionTarget executionTarget() {
        return AgentCapabilityExecutionTarget.MCP;
    }

    @Override
    public boolean supports(AgentCapabilityVersion capabilityVersion) {
        AgentCapabilityVersion requiredCapability = Objects.requireNonNull(
                capabilityVersion,
                "capabilityVersion must not be null"
        );
        return requiredCapability.kind() == AgentCapabilityKind.TOOL
                && requiredCapability.executionTarget() == AgentCapabilityExecutionTarget.MCP
                && (requiredCapability.scope().scope() == io.saasforge.metadata.MetadataScope.TENANT)
                && requiredCapability.inputSchema().path(CONFIG_EXTENSION).isObject()
                && bindingUnavailable(requiredCapability, null) == null;
    }

    @Override
    public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
        CapabilityExecutionCommand requiredCommand =
                Objects.requireNonNull(command, "command must not be null");
        McpCapabilityExecutionConfig config;
        try {
            config = parseConfig(
                    requiredCommand.capabilityVersion().inputSchema().path(CONFIG_EXTENSION),
                    requiredCommand.capabilityVersion().timeoutMillis()
            );
        } catch (IllegalArgumentException exception) {
            return CapabilityResults.rejected(requiredCommand.toolCallId(), CONFIG_INVALID, CONFIG_INVALID);
        }
        MetadataOwner scope = MetadataOwner.tenant(
                requiredCommand.context().appId(),
                requiredCommand.context().tenantId()
        );
        AgentMcpConnection connection = connections.findByCode(scope, config.connectionCode()).orElse(null);
        if (connection == null) {
            return CapabilityResults.rejected(
                    requiredCommand.toolCallId(),
                    CONNECTION_UNAVAILABLE,
                    CONNECTION_UNAVAILABLE
            );
        }
        if (connection.status() != AgentMcpConnectionStatus.ACTIVE) {
            return CapabilityResults.rejected(
                    requiredCommand.toolCallId(),
                    CONNECTION_DISABLED,
                    CONNECTION_DISABLED
            );
        }

        String unavailable = bindingUnavailable(requiredCommand.capabilityVersion(), connection);
        if (unavailable != null) {
            return CapabilityResults.rejected(requiredCommand.toolCallId(), unavailable, unavailable);
        }

        AgentMcpToolCallResult result;
        try {
            result =
                    Objects.requireNonNull(
                            client.callTool(
                                    new AgentMcpToolCallCommand(
                                            connection,
                                            requiredCommand.context(),
                                            config.toolName(),
                                            requiredCommand.proposedArguments(),
                                            config.timeout(),
                                            requiredCommand.idempotencyKey(),
                                            requiredCommand
                                                    .capabilityVersion()
                                                    .inputSchema()
                                                    .path(CONFIG_EXTENSION)
                                                    .path("toolSchemaDigest")
                                                    .asText(), new AgentMcpExecution.Tool(requiredCommand, client.credentialRevision(connection)))),
                            "MCP tool call result must not be null");
        } catch (RuntimeException exception) {
            throw new AgentMcpCapabilityExecutionException(exception.getClass().getName());
        }

        if (result.outcomeUnknown()) {
            throw new AgentRuntimePolicyException("AGENT_TOOL_OUTCOME_UNKNOWN");
        }
        if (result.localDenial() != null) {
            String code = result.localDenial().name();
            return CapabilityResults.rejected(requiredCommand.toolCallId(), code, code);
        }
        return CapabilityResults.executed(
                requiredCommand.toolCallId(),
                safeResult(connection, config, result),
                AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE)
        );
    }

    private String bindingUnavailable(AgentCapabilityVersion capability, AgentMcpConnection loaded) {
        try {
            if (!(capability.scope().scope() == io.saasforge.metadata.MetadataScope.TENANT)) {
                return "AGENT_MCP_BINDING_SCOPE_INVALID";
            }
            JsonNode binding = capability.inputSchema().path(CONFIG_EXTENSION);
            Long connectionId = Long.valueOf(requiredText(binding, "connectionId"));
            Long snapshotId = Long.valueOf(requiredText(binding, "snapshotId"));
            AgentMcpConnection connection = loaded == null
                    ? connections.findById(capability.scope(), connectionId).orElse(null) : loaded;
            if (connection == null || !connection.id().equals(connectionId)
                    || !connection.scope().equals(capability.scope())
                    || !connection.code().equals(requiredText(binding, "connectionCode"))) {
                return CONNECTION_UNAVAILABLE;
            }
            String reason = client.unavailableReason(connection);
            if (reason != null) {
                return reason;
            }
            if (!binding.path("connectionVersionNo").isIntegralNumber()
                    || !binding.path("connectionVersionNo").canConvertToLong()
                    || binding.path("connectionVersionNo").asLong() != connection.versionNo()) {
                return "AGENT_MCP_SNAPSHOT_NOT_CURRENT";
            }
            var snapshot = connections.findDiscoveryById(capability.scope(), connectionId, snapshotId).orElse(null);
            var latest = connections.findLatestDiscovery(capability.scope(), connectionId).orElse(null);
            if (snapshot == null || latest == null || snapshot.connectionVersionNo() != connection.versionNo()
                    || latest.connectionVersionNo() != connection.versionNo()
                    || snapshot.discoveryStatus() != io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus.SUCCEEDED
                    || latest.discoveryStatus() != io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus.SUCCEEDED
                    || !client.credentialsMatch(connection, latest.credentialRevision())
                    || !snapshot.schemaDigest().equals(latest.schemaDigest())
                    || !snapshot.schemaDigest().equals(requiredText(binding, "schemaDigest"))) {
                return "AGENT_MCP_SNAPSHOT_NOT_CURRENT";
            }
            JsonNode tool = io.saasforge.agent.application.mcp.AgentMcpToolSchemas.tool(
                    snapshot.toolsPayload(), requiredText(binding, "toolName"));
            ObjectNode expectedInput = (ObjectNode) tool.path("inputSchema").deepCopy();
            expectedInput.set(CONFIG_EXTENSION, binding);
            if (!expectedInput.equals(capability.inputSchema())
                    || !io.saasforge.agent.application.mcp.AgentMcpToolSchemas.outputSchema(tool).equals(capability.outputSchema())
                    || !requiredText(binding, "toolSchemaDigest").equals(
                    io.saasforge.agent.application.mcp.AgentMcpToolSchemas.toolSchemaDigest(tool))) {
                return "AGENT_MCP_TOOL_SCHEMA_DRIFT";
            }
            return null;
        } catch (RuntimeException exception) {
            return CONFIG_INVALID;
        }
    }

    private JsonNode safeResult(
            AgentMcpConnection connection,
            McpCapabilityExecutionConfig config,
            AgentMcpToolCallResult result
    ) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("schemaVersion", RESULT_SCHEMA_VERSION);
        root.put("connectionCode", connection.code());
        root.put("toolName", config.toolName());
        root.put("isError", result.isError());
        root.set("content", result.content());
        root.set("structuredContent", result.structuredContent());
        return root;
    }

    private static McpCapabilityExecutionConfig parseConfig(JsonNode config, long defaultTimeoutMillis) {
        if (config == null || !config.isObject()) {
            throw new IllegalArgumentException("MCP capability config must be an object");
        }
        return new McpCapabilityExecutionConfig(
                requiredText(config, "connectionCode"),
                requiredText(config, "toolName"),
                Duration.ofMillis(
                        Math.min(
                                defaultTimeoutMillis,
                                optionalPositiveLong(
                                        config, "timeoutMillis", defaultTimeoutMillis))));
    }

    private static String requiredText(JsonNode node, String fieldName) {
        JsonNode child = node.path(fieldName);
        if (!child.isTextual() || child.textValue().isBlank()) {
            throw new IllegalArgumentException(fieldName + " must be text");
        }
        return child.textValue().strip();
    }

    private static long optionalPositiveLong(JsonNode node, String fieldName, long defaultValue) {
        JsonNode child = node.path(fieldName);
        if (child.isMissingNode() || child.isNull()) {
            return defaultValue;
        }
        if (!child.isIntegralNumber() || !child.canConvertToLong() || child.asLong() <= 0L) {
            throw new IllegalArgumentException(fieldName + " must be a positive long");
        }
        return child.asLong();
    }

    private record McpCapabilityExecutionConfig(
            String connectionCode,
            String toolName,
            Duration timeout
    ) {
        private McpCapabilityExecutionConfig {
            if (connectionCode == null || connectionCode.isBlank()) {
                throw new IllegalArgumentException("connectionCode must not be blank");
            }
            if (toolName == null || toolName.isBlank()) {
                throw new IllegalArgumentException("toolName must not be blank");
            }
            Objects.requireNonNull(timeout, "timeout must not be null");
            if (timeout.isZero() || timeout.isNegative()) {
                throw new IllegalArgumentException("timeout must be positive");
            }
        }
    }

    private static final class AgentMcpCapabilityExecutionException extends RuntimeException {

        private AgentMcpCapabilityExecutionException(String exceptionType) {
            super("agent MCP capability execution failed: " + exceptionType);
        }
    }
}
