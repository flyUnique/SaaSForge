package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;

public interface CapabilityExecutor {

    AgentCapabilityExecutionTarget executionTarget();

    boolean supports(AgentCapabilityVersion capabilityVersion);

    CapabilityDispatchResult execute(CapabilityExecutionCommand command);
}
