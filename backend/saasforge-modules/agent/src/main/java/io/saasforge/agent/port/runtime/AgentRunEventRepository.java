package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.scope.AgentRuntimeScope;

import java.util.List;

public interface AgentRunEventRepository {

    void appendAll(List<AgentRunEvent> events);

    List<AgentRunEvent> listAfter(AgentRuntimeScope scope, Long runId, long afterSequence, int limit);
}
