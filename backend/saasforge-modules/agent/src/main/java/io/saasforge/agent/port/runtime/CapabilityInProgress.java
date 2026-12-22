package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.support.AgentContracts;

/** Another dispatch has admitted this tool call; this caller must not accept or reject its result. */
public record CapabilityInProgress(Long toolCallId) implements CapabilityDispatchResult {
    public CapabilityInProgress {
        toolCallId = AgentContracts.requirePositiveId(toolCallId, "toolCallId");
    }
}
