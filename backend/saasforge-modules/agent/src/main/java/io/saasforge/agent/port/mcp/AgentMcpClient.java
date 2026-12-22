package io.saasforge.agent.port.mcp;

import io.saasforge.agent.core.mcp.AgentMcpConnection;

import java.time.Duration;
import java.util.Objects;

public interface AgentMcpClient {

    default AgentMcpDiscoveryResult discover(AgentMcpConnection connection,
                                            Duration timeout) {
        throw new UnsupportedOperationException("MCP discovery is not supported");
    }

    default AgentMcpDiscoveryResult discover(AgentMcpConnection connection,
            Duration timeout, AgentMcpExecution execution) {
        return discover(connection, timeout);
    }

    default String credentialRevision(AgentMcpConnection connection) {
        return "none";
    }

    default boolean credentialsMatch(AgentMcpConnection connection, String expectedRevision) {
        return expectedRevision.equals(credentialRevision(connection));
    }

    default void requireDiscoveryAuthority(AgentMcpConnection connection, AgentMcpExecution.Discovery discovery) { }

    default String unavailableReason(AgentMcpConnection connection) {
        Objects.requireNonNull(connection, "connection must not be null");
        return null;
    }

    AgentMcpToolCallResult callTool(AgentMcpToolCallCommand command);

    default AgentMcpResourceReadResult readResource(AgentMcpResourceReadCommand command) {
        throw new UnsupportedOperationException("MCP resource read is not supported");
    }

    default AgentMcpPromptGetResult getPrompt(AgentMcpPromptGetCommand command) {
        throw new UnsupportedOperationException("MCP prompt get is not supported");
    }
}
