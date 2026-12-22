package io.saasforge.agent.port.mcp;

import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Duration;
import java.util.Objects;

public record AgentMcpResourceReadCommand(
        AgentMcpConnection connection,
        AgentRuntimeScope scope,
        AgentRunIdentitySnapshot identitySnapshot,
        String uri,
        Duration timeout,
        String idempotencyKey,
        String expectedDescriptorDigest,
        String expectedTemplate,
        AgentMcpExecution.Skill execution
) {
    public AgentMcpResourceReadCommand {
        connection = Objects.requireNonNull(connection, "connection must not be null");
        scope = Objects.requireNonNull(scope, "scope must not be null");
        identitySnapshot = Objects.requireNonNull(identitySnapshot, "identitySnapshot must not be null");
        identitySnapshot.validateScope(scope);
        if (!connection.scope().appId().equals(scope.sourceAppId())
                || !connection.scope().tenantId().equals(scope.tenantId())) {
            throw new IllegalArgumentException("connection scope must match runtime scope");
        }
        uri = AgentContracts.requireNonBlank(uri, "uri");
        timeout = Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        if (expectedDescriptorDigest != null) {
            expectedDescriptorDigest = AgentContracts.requireLowercaseHex64(expectedDescriptorDigest, "expectedDescriptorDigest");
        }
        if (expectedTemplate != null) {
            io.saasforge.agent.core.mcp.AgentMcpResourceTemplates.validate(expectedTemplate);
            Objects.requireNonNull(expectedDescriptorDigest, "expectedDescriptorDigest is required for template reads");
        }
    }

    public AgentMcpResourceReadCommand(AgentMcpConnection connection, AgentRuntimeScope scope,
            AgentRunIdentitySnapshot identitySnapshot, String uri, Duration timeout, String idempotencyKey,
            String expectedDescriptorDigest) {
        this(connection, scope, identitySnapshot, uri, timeout, idempotencyKey, expectedDescriptorDigest, null, null);
    }

    public AgentMcpResourceReadCommand(AgentMcpConnection connection, AgentRuntimeScope scope,
            AgentRunIdentitySnapshot identitySnapshot, String uri, Duration timeout, String idempotencyKey) {
        this(connection, scope, identitySnapshot, uri, timeout, idempotencyKey, null, null, null);
    }

    public AgentMcpResourceReadCommand(AgentMcpConnection connection, AgentRuntimeScope scope,
            AgentRunIdentitySnapshot identitySnapshot, String uri, Duration timeout, String idempotencyKey,
            String expectedDescriptorDigest, String expectedTemplate) {
        this(connection, scope, identitySnapshot, uri, timeout, idempotencyKey, expectedDescriptorDigest, expectedTemplate, null);
    }

    @Override
    public String toString() {
        return "AgentMcpResourceReadCommand[connectionCode=" + connection.code()
                + ",idempotencyKey=" + idempotencyKey + "]";
    }
}
