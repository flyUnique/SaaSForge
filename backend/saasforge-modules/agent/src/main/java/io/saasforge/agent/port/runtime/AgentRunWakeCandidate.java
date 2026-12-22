package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record AgentRunWakeCandidate(
        AgentRuntimeScope scope, Long runId, Long asyncJobId, long runVersion) {
    public AgentRunWakeCandidate {
        Objects.requireNonNull(scope, "scope must not be null");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        runVersion = AgentContracts.requireNonNegative(runVersion, "runVersion");
    }
}
