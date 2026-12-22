package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.security.SecurityContext;

public interface AgentOutputEventProjection {
    AgentRunEvent project(SecurityContext viewer, AgentRun run, AgentRunEvent event);
}
