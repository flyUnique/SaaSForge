package io.saasforge.agent.port.execution;

import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;

public record AgentRunDispatchResult(
        Long asyncJobId,
        Instant deadlineAt
) {
    public AgentRunDispatchResult {
        asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        deadlineAt = AgentContracts.requireInstant(deadlineAt, "deadlineAt");
    }
}
