package io.saasforge.agent.port.mcp;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.SecurityContext;

import java.time.Duration;
import java.util.Objects;

public record AgentMcpToolCallCommand(
        AgentMcpConnection connection,
        SecurityContext context,
        String toolName,
        JsonNode arguments,
        Duration timeout,
        String idempotencyKey,
        String expectedToolSchemaDigest,
        AgentMcpExecution.Tool execution
) {
    public AgentMcpToolCallCommand {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(context, "context must not be null");
        toolName = AgentContracts.requireNonBlank(toolName, "toolName");
        arguments = Objects.requireNonNull(arguments, "arguments must not be null").deepCopy();
        timeout = Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
    }

    public AgentMcpToolCallCommand(AgentMcpConnection connection, SecurityContext context, String toolName,
            JsonNode arguments, Duration timeout, String idempotencyKey) {
        this(connection, context, toolName, arguments, timeout, idempotencyKey, null, null);
    }

    public AgentMcpToolCallCommand(AgentMcpConnection connection, SecurityContext context, String toolName,
            JsonNode arguments, Duration timeout, String idempotencyKey, String expectedToolSchemaDigest) {
        this(connection, context, toolName, arguments, timeout, idempotencyKey, expectedToolSchemaDigest, null);
    }

    @Override
    public JsonNode arguments() {
        return arguments.deepCopy();
    }

    @Override
    public String toString() {
        return "AgentMcpToolCallCommand[connectionCode=" + connection.code()
                + ",toolName=" + toolName
                + ",idempotencyKey=" + idempotencyKey + "]";
    }
}
