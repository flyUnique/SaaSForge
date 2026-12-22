package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.capability.AgentCapabilityVersion;

public interface LocalTrustedCapabilityHandler {

    /** Pure supported definition contract; no fake native version is constructed for admission. */
    boolean supportsDefinition(io.saasforge.agent.core.capability.AgentCapabilityDeclaration declaration);

    /** Stable full deployment manifest digest for this definition; changes fence prepared publications. */
    String deploymentRevision(io.saasforge.agent.core.capability.AgentCapabilityDeclaration declaration);

    boolean supports(AgentCapabilityVersion capabilityVersion);

    /** Explicitly permits a standalone, read-only sample without Agent/Workflow runtime records. */
    default boolean supportsReadOnlySample(AgentCapabilityVersion capabilityVersion) {
        return false;
    }

    CapabilityDispatchResult execute(CapabilityExecutionCommand command);
}
