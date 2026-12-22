package io.saasforge.app.agent.mcp;

import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.port.mcp.AgentMcpCredentialResolver;
import io.saasforge.agent.port.mcp.AgentMcpExecution;

import java.time.Duration;
import java.util.Map;
import java.util.function.BiFunction;

/** Used by explicit local connector fixtures. The application wires the managed resolver. */
public final class UnauthenticatedAgentMcpCredentials implements AgentMcpCredentialResolver {
    @Override
    public String credentialRevision(AgentMcpConnection connection) {
        return "none";
    }

    @Override
    public Session admit(AgentMcpConnection connection, AgentMcpExecution execution, Duration timeout) {
        return new Session() {
            @Override
            public <T> T dispatch(Duration remaining, BiFunction<Map<String, String>, Duration, T> wire) {
                return wire.apply(Map.of(), remaining);
            }
        };
    }
}
