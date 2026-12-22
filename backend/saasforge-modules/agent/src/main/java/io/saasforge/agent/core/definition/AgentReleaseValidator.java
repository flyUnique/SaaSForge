package io.saasforge.agent.core.definition;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;

import java.time.Duration;
import java.util.Objects;

public final class AgentReleaseValidator {

    private final PlatformHardPolicy platformHardPolicy;
    private final AiInvocationRetentionPolicy aiInvocationRetentionPolicy;

    public AgentReleaseValidator(
            PlatformHardPolicy platformHardPolicy,
            AiInvocationRetentionPolicy aiInvocationRetentionPolicy
    ) {
        this.platformHardPolicy = Objects.requireNonNull(platformHardPolicy, "platformHardPolicy must not be null");
        this.aiInvocationRetentionPolicy = Objects.requireNonNull(aiInvocationRetentionPolicy, "aiInvocationRetentionPolicy must not be null");
    }

    public void validate(AgentReleaseContent content) {
        Objects.requireNonNull(content, "content must not be null");
        requireAtMost(content.maxModelTurns(), platformHardPolicy.maxModelTurnsPerRun(), "maxModelTurns");
        requireAtMost(content.maxToolCalls(), platformHardPolicy.maxToolCallsPerRun(), "maxToolCalls");
        requireAtMost(content.maxWriteActions(), platformHardPolicy.maxWriteActionsPerRun(), "maxWriteActions");
        requireAtMost(content.maxWallClockMillis(), platformHardPolicy.maxWallClockMillisPerRun(), "maxWallClockMillis");
        requireAtMost(content.maxInputTokens(), platformHardPolicy.maxInputTokensPerRun(), "maxInputTokens");
        requireAtMost(content.maxOutputTokens(), platformHardPolicy.maxOutputTokensPerRun(), "maxOutputTokens");
        requireAtMost(content.maxOutputBytes(), platformHardPolicy.maxOutputBytesPerRun(), "maxOutputBytes");
        requireRiskFloor(content.minimumRiskLevel(), platformHardPolicy.minimumRiskLevel());
        requireApprovalFloor(content.minimumApprovalMode(), platformHardPolicy.minimumApprovalMode());
        requireRetentionWithin(content.retentionPolicy(), platformHardPolicy.maximumRetentionPolicy());
        requireTimingWithin(content.timingPolicy(), platformHardPolicy.maximumTimingPolicy(), content.maxWallClockMillis());
        requireRunLifetimeShorterThanAiRetention(content.maxWallClockMillis());
    }

    private static void requireAtMost(long value, long ceiling, String field) {
        if (value > ceiling) {
            throw new IllegalArgumentException(field + " exceeds platform ceiling");
        }
    }

    private static void requireRiskFloor(AgentCapabilityRiskLevel releaseFloor, AgentCapabilityRiskLevel platformFloor) {
        if (releaseFloor.rank() < platformFloor.rank()) {
            throw new IllegalArgumentException("minimumRiskLevel is below platform floor");
        }
    }

    private static void requireApprovalFloor(AgentApprovalMode releaseFloor, AgentApprovalMode platformFloor) {
        if (releaseFloor.rank() < platformFloor.rank()) {
            throw new IllegalArgumentException("minimumApprovalMode is below platform floor");
        }
    }

    private static void requireRetentionWithin(AgentRetentionPolicy releasePolicy, AgentRetentionPolicy maximumPolicy) {
        requireDurationAtMost(releasePolicy.messageContent(), maximumPolicy.messageContent(), "retentionPolicy.messageContent");
        requireDurationAtMost(releasePolicy.toolArguments(), maximumPolicy.toolArguments(), "retentionPolicy.toolArguments");
        requireDurationAtMost(releasePolicy.toolResult(), maximumPolicy.toolResult(), "retentionPolicy.toolResult");
        requireDurationAtMost(
                releasePolicy.approvalFrozenArguments(),
                maximumPolicy.approvalFrozenArguments(),
                "retentionPolicy.approvalFrozenArguments"
        );
    }

    private static void requireTimingWithin(
            AgentTimingPolicy releasePolicy,
            AgentTimingPolicy maximumPolicy,
            long maxWallClockMillis
    ) {
        requireDurationAtMost(releasePolicy.approvalTtl(), maximumPolicy.approvalTtl(), "timingPolicy.approvalTtl");
        if (releasePolicy.approvalTtl().toMillis() > maxWallClockMillis) {
            throw new IllegalArgumentException("approvalTtl must not exceed maxWallClockMillis");
        }
    }

    private void requireRunLifetimeShorterThanAiRetention(long maxWallClockMillis) {
        Duration maxWallClock = Duration.ofMillis(maxWallClockMillis);
        if (maxWallClock.compareTo(aiInvocationRetentionPolicy.governedResponseRetention()) >= 0) {
            throw new IllegalArgumentException("maxWallClockMillis must be shorter than governedResponseRetention");
        }
    }

    private static void requireDurationAtMost(Duration value, Duration ceiling, String field) {
        if (value.compareTo(ceiling) > 0) {
            throw new IllegalArgumentException(field + " exceeds platform ceiling");
        }
    }
}
