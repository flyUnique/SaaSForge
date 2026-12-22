package io.saasforge.agent.port.execution;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record AgentRunDispatchRequest(
        AgentRuntimeScope scope,
        Long threadId,
        Long runId,
        PrincipalType requesterPrincipalType,
        Long requesterPrincipalId,
        String idempotencyKey,
        String traceId,
        Map<String, Object> asyncJobMetadata,
        Duration timeout
) {
    public AgentRunDispatchRequest {
        Objects.requireNonNull(scope, "scope must not be null");
        threadId = AgentContracts.requirePositiveId(threadId, "threadId");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        requesterPrincipalType = Objects.requireNonNull(
                requesterPrincipalType,
                "requesterPrincipalType must not be null"
        );
        requesterPrincipalId = AgentContracts.requirePositiveId(requesterPrincipalId, "requesterPrincipalId");
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        traceId = AgentContracts.requireNonBlank(traceId, "traceId");
        asyncJobMetadata = copyMetadata(asyncJobMetadata);
        timeout = Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    private static Map<String, Object> copyMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copied = new LinkedHashMap<>();
        metadata.forEach((key, value) -> copied.put(
                AgentContracts.requireNonBlank(key, "asyncJobMetadata key"),
                Objects.requireNonNull(value, "asyncJobMetadata value must not be null")
        ));
        return Map.copyOf(copied);
    }
}
