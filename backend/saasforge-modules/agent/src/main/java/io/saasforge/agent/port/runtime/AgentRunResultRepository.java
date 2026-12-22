package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentRunResult;
import io.saasforge.agent.core.scope.AgentRuntimeScope;

import java.util.Optional;

public interface AgentRunResultRepository {
    Optional<AgentRunResult> findByRunId(AgentRuntimeScope scope, Long runId);

    AgentRunResult insert(AgentRunResult result);
}
