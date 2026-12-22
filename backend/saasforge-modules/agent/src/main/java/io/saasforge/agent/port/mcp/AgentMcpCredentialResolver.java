package io.saasforge.agent.port.mcp;

import io.saasforge.agent.core.mcp.AgentMcpConnection;

import java.time.Duration;
import java.util.Map;
import java.util.function.BiFunction;

/** Admission reads safe credential facts. Each wire operation separately resolves and fences material. */
public interface AgentMcpCredentialResolver {
    String credentialRevision(AgentMcpConnection connection);

    default void requireDiscoveryAuthority(AgentMcpConnection connection, AgentMcpExecution.Discovery discovery) { }

    Session admit(AgentMcpConnection connection, AgentMcpExecution execution, Duration timeout);

    interface Session {
        <T> T dispatch(Duration remaining, BiFunction<Map<String, String>, Duration, T> wire);
    }
}
