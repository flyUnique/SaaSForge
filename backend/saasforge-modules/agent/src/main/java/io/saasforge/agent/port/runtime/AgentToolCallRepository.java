package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolTerminalizationSummary;
import io.saasforge.agent.core.scope.AgentRuntimeScope;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AgentToolCallRepository {

    void insert(AgentToolCall toolCall);

    Optional<AgentToolCall> findBySdkToolCallId(
            AgentRuntimeScope scope, Long runId, String sdkToolCallId);

    boolean hasUncertainCall(AgentRuntimeScope scope, Long runId);

    Optional<AgentToolCall> findById(AgentRuntimeScope scope, Long toolCallId);

    /** Locks the exact scoped ToolCall when the adapter supports row locking. */
    Optional<AgentToolCall> findByIdForUpdate(AgentRuntimeScope scope, Long toolCallId);

    List<AgentToolCall> findPendingByRunId(AgentRuntimeScope scope, Long runId);

    List<AgentToolCall> findByRunId(AgentRuntimeScope scope, Long runId, long afterIdExclusive, int limit);

    Optional<AgentToolCall> findTerminalByIdempotencyKey(AgentRuntimeScope scope, Long runId, String idempotencyKey);

    boolean updateIfVersionMatches(AgentToolCall next, long expectedVersionNo);

    AgentToolTerminalizationSummary terminalizeAllActiveForRun(
            AgentRuntimeScope scope,
            Long runId,
            Instant terminalAt,
            String safeReasonCode);
}
