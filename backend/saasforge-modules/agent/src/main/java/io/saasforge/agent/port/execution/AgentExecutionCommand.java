package io.saasforge.agent.port.execution;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record AgentExecutionCommand(
        AgentRuntimeScope scope, Long runId, Long asyncJobId, int deliveryAttempt) {
    public AgentExecutionCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        deliveryAttempt = AgentContracts.requirePositive(deliveryAttempt, "deliveryAttempt");
    }
}
