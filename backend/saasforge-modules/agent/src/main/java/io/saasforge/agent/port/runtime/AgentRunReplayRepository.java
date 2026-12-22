package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentRunReplay;
import io.saasforge.agent.core.scope.AgentRuntimeScope;

import java.util.List;
import java.util.Optional;

public interface AgentRunReplayRepository {
    void insert(AgentRunReplay replay);
    Optional<AgentRunReplay> findBySourceAndIdempotencyKey(
            AgentRuntimeScope scope, Long sourceRunId, String idempotencyKey);
    List<AgentRunReplay> findByRun(AgentRuntimeScope scope, Long runId);
}
