package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public record AgentRunDeliveryCandidate(
        AgentRuntimeScope scope,
        Long runId,
        Long asyncJobId,
        long runVersion,
        Instant deadlineAt
) {
    public AgentRunDeliveryCandidate {
        Objects.requireNonNull(scope, "scope must not be null");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        runVersion = AgentContracts.requireNonNegative(runVersion, "runVersion");
        deadlineAt = AgentContracts.requireInstant(deadlineAt, "deadlineAt");
    }
}
