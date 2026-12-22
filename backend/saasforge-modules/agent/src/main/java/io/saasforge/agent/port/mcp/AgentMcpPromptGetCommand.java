package io.saasforge.agent.port.mcp;

import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

public record AgentMcpPromptGetCommand(
        AgentMcpConnection connection,
        AgentRuntimeScope scope,
        AgentRunIdentitySnapshot identitySnapshot,
        String name,
        Map<String, String> arguments,
        Duration timeout,
        String idempotencyKey,
        String expectedDescriptorDigest,
        AgentMcpExecution.Skill execution
) {
    public AgentMcpPromptGetCommand {
        connection = Objects.requireNonNull(connection, "connection must not be null");
        scope = Objects.requireNonNull(scope, "scope must not be null");
        identitySnapshot = Objects.requireNonNull(identitySnapshot, "identitySnapshot must not be null");
        identitySnapshot.validateScope(scope);
        if (!connection.scope().appId().equals(scope.sourceAppId())
                || !connection.scope().tenantId().equals(scope.tenantId())) {
            throw new IllegalArgumentException("connection scope must match runtime scope");
        }
        name = AgentContracts.requireNonBlank(name, "name");
        Objects.requireNonNull(arguments, "arguments must not be null");
        for (Map.Entry<?, ?> argument : arguments.entrySet()) {
            if (!(argument.getKey() instanceof String key) || key.isBlank()
                    || !(argument.getValue() instanceof String)) {
                throw new IllegalArgumentException("arguments must have nonblank string keys and string values");
            }
        }
        arguments = Map.copyOf(arguments);
        timeout = Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        if (expectedDescriptorDigest != null) {
            expectedDescriptorDigest = AgentContracts.requireLowercaseHex64(expectedDescriptorDigest, "expectedDescriptorDigest");
        }
    }

    public AgentMcpPromptGetCommand(AgentMcpConnection connection, AgentRuntimeScope scope,
            AgentRunIdentitySnapshot identitySnapshot, String name, Map<String, String> arguments,
            Duration timeout, String idempotencyKey) {
        this(connection, scope, identitySnapshot, name, arguments, timeout, idempotencyKey, null, null);
    }

    public AgentMcpPromptGetCommand(AgentMcpConnection connection, AgentRuntimeScope scope,
            AgentRunIdentitySnapshot identitySnapshot, String name, Map<String, String> arguments, Duration timeout,
            String idempotencyKey, String expectedDescriptorDigest) {
        this(connection, scope, identitySnapshot, name, arguments, timeout, idempotencyKey, expectedDescriptorDigest, null);
    }

    @Override
    public String toString() {
        return "AgentMcpPromptGetCommand[connectionCode=" + connection.code()
                + ",idempotencyKey=" + idempotencyKey + "]";
    }
}
