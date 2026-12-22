package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import java.util.Objects;

/** An explicit target registration, independent of the composite deployment port bean. */
public record AgentCapabilityDeploymentTarget(AgentCapabilityExecutionTarget executionTarget, AgentCapabilityDeploymentPort deployment) {
    public AgentCapabilityDeploymentTarget {
        Objects.requireNonNull(executionTarget); Objects.requireNonNull(deployment);
    }
}
