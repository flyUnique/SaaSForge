package io.saasforge.agent.core.policy;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;

import java.util.Objects;

public record PlatformHardPolicy(
        boolean executionEnabled,
        int maxModelTurnsPerRun,
        int maxToolCallsPerRun,
        int maxWriteActionsPerRun,
        long maxWallClockMillisPerRun,
        long maxInputTokensPerRun,
        long maxOutputTokensPerRun,
        long maxOutputBytesPerRun,
        AgentRetentionPolicy maximumRetentionPolicy,
        AgentTimingPolicy maximumTimingPolicy,
        AgentCapabilityRiskLevel minimumRiskLevel,
        AgentApprovalMode minimumApprovalMode
) {
    public PlatformHardPolicy {
        requirePositive(maxModelTurnsPerRun, "maxModelTurnsPerRun");
        requirePositive(maxToolCallsPerRun, "maxToolCallsPerRun");
        requirePositive(maxWriteActionsPerRun, "maxWriteActionsPerRun");
        requirePositive(maxWallClockMillisPerRun, "maxWallClockMillisPerRun");
        requirePositive(maxInputTokensPerRun, "maxInputTokensPerRun");
        requirePositive(maxOutputTokensPerRun, "maxOutputTokensPerRun");
        requirePositive(maxOutputBytesPerRun, "maxOutputBytesPerRun");
        Objects.requireNonNull(maximumRetentionPolicy, "maximumRetentionPolicy must not be null");
        Objects.requireNonNull(maximumTimingPolicy, "maximumTimingPolicy must not be null");
        Objects.requireNonNull(minimumRiskLevel, "minimumRiskLevel must not be null");
        Objects.requireNonNull(minimumApprovalMode, "minimumApprovalMode must not be null");
    }

    public AgentCapabilityRiskLevel tightestRiskFloor(AgentCapabilityRiskLevel candidate) {
        return minimumRiskLevel.tightestWith(candidate);
    }

    public AgentApprovalMode tightestApprovalFloor(AgentApprovalMode candidate) {
        return minimumApprovalMode.tightestWith(candidate);
    }

    private static void requirePositive(int value, String field) {
        if (value <= 0) {
            throw new IllegalArgumentException("agent " + field + " must be positive");
        }
    }

    private static void requirePositive(long value, String field) {
        if (value <= 0) {
            throw new IllegalArgumentException("agent " + field + " must be positive");
        }
    }
}
