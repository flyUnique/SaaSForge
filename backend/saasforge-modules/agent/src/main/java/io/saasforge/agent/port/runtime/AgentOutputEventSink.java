package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentOutputEvent;
import io.saasforge.agent.core.scope.AgentRuntimeScope;

public interface AgentOutputEventSink {
    void append(AgentRuntimeScope scope, AgentOutputEvent event);
}
