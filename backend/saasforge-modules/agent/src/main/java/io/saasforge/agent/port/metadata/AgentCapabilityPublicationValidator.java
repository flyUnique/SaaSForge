package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.security.SecurityContext;

/** Target-owned admission, rechecked before a native version becomes active. */
public interface AgentCapabilityPublicationValidator {
    AgentCapabilityExecutionTarget executionTarget();

    void validate(SecurityContext context, AgentCapabilityVersion version);
}
