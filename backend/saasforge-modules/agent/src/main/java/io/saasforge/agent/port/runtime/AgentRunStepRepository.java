package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AgentRunStepRepository {

    void insert(AgentRunStep step);

    /** Caller holds the owning run/session admission lock. */
    int nextObservationNumber(AgentRuntimeScope scope, Long runId);

    Optional<AgentRunStep> findById(AgentRuntimeScope scope, Long stepId);

    Optional<AgentRunStep> findActiveByRunId(AgentRuntimeScope scope, Long runId);

    List<AgentRunStep> listByRunId(AgentRuntimeScope scope, Long runId, int afterStepNoExclusive, int limit);

    boolean updateIfVersionMatches(AgentRunStep next, long expectedVersionNo);

    int cancelAllActiveForRun(AgentRuntimeScope scope, Long runId, Instant cancelledAt);
}
