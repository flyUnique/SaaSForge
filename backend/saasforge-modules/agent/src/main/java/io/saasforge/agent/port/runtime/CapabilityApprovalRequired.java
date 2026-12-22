package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;

public record CapabilityApprovalRequired(
        Long toolCallId,
        Long approvalId,
        Instant expiresAt
) implements CapabilityDispatchResult {
    public CapabilityApprovalRequired {
        toolCallId = AgentContracts.requirePositiveId(toolCallId, "toolCallId");
        approvalId = AgentContracts.requirePositiveId(approvalId, "approvalId");
        expiresAt = AgentContracts.requireInstant(expiresAt, "expiresAt");
    }
}
