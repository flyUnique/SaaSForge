package io.saasforge.agent.port.execution;

import io.saasforge.agent.core.scope.AgentRuntimeScope;

public interface AgentExecutionPort {
    AgentExecutionResult execute(AgentExecutionCommand command);

    void cancel(AgentRuntimeScope scope, Long runId);
}
