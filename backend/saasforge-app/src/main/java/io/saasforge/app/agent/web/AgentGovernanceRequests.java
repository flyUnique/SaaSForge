package io.saasforge.app.agent.web;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;

public final class AgentGovernanceRequests {

    private AgentGovernanceRequests() {
    }

    public record Decision(
            String decisionEventId,
            String safeReason
    ) {
    }

    public record PutPolicy(
            Boolean executionEnabled,
            Integer maxModelTurns,
            Integer maxToolCalls,
            Integer maxWriteActions,
            String maxWallClockMillis,
            String maxInputTokens,
            String maxOutputTokens,
            String maxOutputBytes,
            AgentCapabilityRiskLevel minimumRiskLevel,
            AgentApprovalMode minimumApprovalMode,
            String expectedVersion
    ) {
    }
}
