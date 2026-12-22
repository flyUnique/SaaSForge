package io.saasforge.agent.core.policy;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record AgentPolicyContent(
        boolean executionEnabled,
        int maxModelTurns,
        int maxToolCalls,
        int maxWriteActions,
        long maxWallClockMillis,
        long maxInputTokens,
        long maxOutputTokens,
        long maxOutputBytes,
        AgentCapabilityRiskLevel minimumRiskLevel,
        AgentApprovalMode minimumApprovalMode
) {
    public AgentPolicyContent {
        maxModelTurns = AgentContracts.requirePositive(maxModelTurns, "maxModelTurns");
        maxToolCalls = AgentContracts.requirePositive(maxToolCalls, "maxToolCalls");
        maxWriteActions = AgentContracts.requirePositive(maxWriteActions, "maxWriteActions");
        maxWallClockMillis = AgentContracts.requirePositive(maxWallClockMillis, "maxWallClockMillis");
        maxInputTokens = AgentContracts.requirePositive(maxInputTokens, "maxInputTokens");
        maxOutputTokens = AgentContracts.requirePositive(maxOutputTokens, "maxOutputTokens");
        maxOutputBytes = AgentContracts.requirePositive(maxOutputBytes, "maxOutputBytes");
        Objects.requireNonNull(minimumRiskLevel, "minimumRiskLevel must not be null");
        Objects.requireNonNull(minimumApprovalMode, "minimumApprovalMode must not be null");
    }
}
