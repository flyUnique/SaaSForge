package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.support.AgentContracts;

public record CapabilityRejected(
        Long toolCallId,
        String policyCode,
        String safeMessage
) implements CapabilityDispatchResult {
    public CapabilityRejected {
        toolCallId = AgentContracts.requirePositiveId(toolCallId, "toolCallId");
        policyCode = AgentContracts.requireNonBlank(policyCode, "policyCode");
        safeMessage = AgentContracts.requireNonBlank(safeMessage, "safeMessage");
    }
}
