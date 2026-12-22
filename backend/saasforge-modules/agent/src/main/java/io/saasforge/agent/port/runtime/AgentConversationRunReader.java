package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import java.util.List;
import java.util.Optional;

public interface AgentConversationRunReader {

    Optional<Turn> latest(AgentRuntimeScope scope, Long threadId, long beforeSequence);

    List<Turn> forMessages(
            AgentRuntimeScope scope, Long threadId, List<Long> messageIds, List<Long> outputRunIds);

    record Turn(
            Long runId, Long inputMessageId, Long finalMessageId, AgentRunStatus status, String safeErrorCode) {}
}
